package com.lulabs.wakelu.link.push

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Base64
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Google Play services (GmsCore) side of FCM, framework only.
 *
 * What this talks to is NOT a public API. It is the IPC contract between Google's closed play-services-cloud-messaging
 * library (Rpc) and GmsCore, which every app built with firebase-messaging uses today (legacy "register3" flow;
 * GmsRpc.java is still the default path in firebase-messaging 26.0.x unless the app opts into V1 registration).
 * Request extras = firebase-messaging GmsRpc.setDefaultAttributesToBundle (commit 5b6db7c2). Transports and reply
 * shapes = microG GmsCore's open-source re-implementation of the Play services side (PushRegisterService.kt,
 * PushRegisterHandler, InstanceIdRpc.java, CloudMessagingRpc.java; commit a03b082d). Google's own closed binaries were
 * NOT decompiled (their license terms forbid decompiling / reverse engineering).
 *
 * Attribution: request fields ported from firebase-android-sdk (https://github.com/firebase/firebase-android-sdk),
 * Copyright Google LLC; transport and reply handling follow microG GmsCore (https://github.com/microg/GmsCore),
 * Copyright microG Project Team. Both are licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). Changes: Kotlin rewrite on the Android framework only.
 *
 *  - BIND: bindService(c2dm.intent.REGISTER @ gms) -> Messenger; Message(what, arg1=id, replyTo, data={pkg, oneWay,
 *    data=<extras>}); reply Message(arg1=id, data={data=<result>} | {unsupported=true} | {ack=true}).
 *  - BROADCAST: sendBroadcast(com.google.iid.TOKEN_REQUEST @ gms) with the extras + app (self PendingIntent) +
 *    kid "|ID|n|" + google.messenger; reply = Message(obj = Intent c2dm.intent.REGISTRATION {registration_id |
 *    unregistered | error}).
 * Blocking calls: worker thread only.
 */
object Gms {
    const val PKG = "com.google.android.gms"
    const val PERM_SEND = "com.google.android.c2dm.permission.SEND"
    const val ACTION_TOKEN_REQUEST = "com.google.iid.TOKEN_REQUEST"
    const val ACTION_REGISTER = "com.google.android.c2dm.intent.REGISTER"
    const val ACTION_REGISTRATION = "com.google.android.c2dm.intent.REGISTRATION"

    /** firebase-messaging's "cliv" shape ("fcm-" + SDK version); 26.0.1 = latest released at the pinned commit. */
    const val CLIENT_VERSION = "fcm-26.0.1"

    const val WHAT_REQUEST = 1   // two-way bundle request (register / delete)
    const val WHAT_ACK = 2       // one-way "message handled" (Rpc.messageHandled)

    enum class State { OK, MISSING, DISABLED, NOT_GENUINE, NO_IID_ENDPOINT }

    class Availability(val state: State, val versionCode: Int, val tokenReceivers: Int, val registerServices: Int) {
        val usable: Boolean get() = state == State.OK
        override fun toString() = "$state gms=$versionCode tokenReceivers=$tokenReceivers registerServices=$registerServices"
    }

    enum class Transport { BIND, BROADCAST }

    class RpcResult(val via: Transport, val result: Bundle?, rawError: String?, val ms: Long, val replyKeys: List<String>) {
        private val reg: String? = result?.getString("registration_id")?.let { stripKid(it) }
        /** A structured "|ID|n|RST|…" registration reply means "identity reset" (microG InstanceIdRpc): an error. */
        val error: String? = rawError ?: if (reg == "RST") "RST" else null
        val token: String? get() = if (error != null) null else reg?.takeIf { it != "MESSENGER" && it.isNotEmpty() }
        val unregistered: String? get() = result?.getString("unregistered")
        override fun toString(): String = "via=$via ms=$ms replyKeys=$replyKeys" +
            (error?.let { " error=$it" } ?: "") + (token?.let { " token=" + FcmLog.redact(it) } ?: "") +
            (unregistered?.let { " unregistered=$it" } ?: "")
    }

    /**
     * Play services usable for push? GoogleApiAvailability is not available without the AAR, so: installed, enabled,
     * holds the signature-level c2dm SEND permission (only the real Play services can), and exposes an IID endpoint.
     * Needs <queries><package android:name="com.google.android.gms"/></queries> (API 30+ package visibility).
     */
    @Suppress("DEPRECATION")
    fun availability(ctx: Context): Availability {
        val pm = ctx.packageManager
        val ai = try {
            pm.getApplicationInfo(PKG, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return Availability(State.MISSING, 0, 0, 0)
        }
        val vc = try { pm.getPackageInfo(PKG, 0).versionCode } catch (e: Exception) { 0 }
        if (!ai.enabled) return Availability(State.DISABLED, vc, 0, 0)
        if (pm.checkPermission(PERM_SEND, PKG) != PackageManager.PERMISSION_GRANTED) return Availability(State.NOT_GENUINE, vc, 0, 0)
        val r = pm.queryBroadcastReceivers(Intent(ACTION_TOKEN_REQUEST).setPackage(PKG), 0).size
        val s = pm.queryIntentServices(Intent(ACTION_REGISTER).setPackage(PKG), 0).size
        if (r == 0 && s == 0) return Availability(State.NO_IID_ENDPOINT, vc, r, s)
        return Availability(State.OK, vc, r, s)
    }

    /** GmsRpc.setDefaultAttributesToBundle, field for field (minus the optional heartbeat/user-agent pair). */
    @Suppress("DEPRECATION")
    fun tokenRequest(ctx: Context, senderId: String, gmpAppId: String, fid: String, fisAuthToken: String?, delete: Boolean): Bundle {
        val b = Bundle()
        if (delete) b.putString("delete", "1")
        b.putString("scope", "*")
        b.putString("sender", senderId)
        b.putString("subtype", senderId)
        b.putString("gmp_app_id", gmpAppId)
        b.putString("gmsv", availabilityVersion(ctx).toString())
        b.putString("osv", Build.VERSION.SDK_INT.toString())
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        b.putString("app_ver", pi.versionCode.toString())
        b.putString("app_ver_name", pi.versionName)
        b.putString("firebase-app-name-hash", base64Url(MessageDigest.getInstance("SHA-1").digest("[DEFAULT]".toByteArray())))
        if (!fisAuthToken.isNullOrEmpty()) b.putString("Goog-Firebase-Installations-Auth", fisAuthToken)
        b.putString("appid", fid)
        b.putString("cliv", CLIENT_VERSION)
        return b
    }

    @Suppress("DEPRECATION")
    private fun availabilityVersion(ctx: Context): Int =
        try { ctx.packageManager.getPackageInfo(PKG, 0).versionCode } catch (e: Exception) { 0 }

    /** This app's versionCode as a string (token freshness bookkeeping). */
    fun appVersionCode(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toString() } catch (e: Exception) { "" }

    private val ids = AtomicInteger((SystemClock.elapsedRealtime() and 0x7fff).toInt())
    private val rpcThread: HandlerThread by lazy { HandlerThread("link-gms-rpc").apply { start() } }

    fun rpc(ctx: Context, data: Bundle, via: Transport, timeoutMs: Long = 30_000): RpcResult =
        if (via == Transport.BIND) viaBind(ctx, WHAT_REQUEST, data, false, timeoutMs) else viaBroadcast(ctx, data, timeoutMs)

    /** Best-effort "message handled" ack (Rpc.messageHandled equivalent). Never required for delivery. */
    fun ack(ctx: Context, messageId: String): RpcResult =
        viaBind(ctx, WHAT_ACK, Bundle().apply { putString("google.message_id", messageId) }, true, 5_000)

    private fun selfAuth(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, 0, Intent().setPackage("com.google.example.invalidpackage"), PendingIntent.FLAG_IMMUTABLE)

    private fun viaBind(ctx: Context, what: Int, data: Bundle, oneWay: Boolean, timeoutMs: Long): RpcResult {
        val t0 = SystemClock.elapsedRealtime()
        fun done(res: Bundle?, err: String?, keys: List<String> = emptyList()) =
            RpcResult(Transport.BIND, res, err, SystemClock.elapsedRealtime() - t0, keys)
        val app = ctx.applicationContext
        val binderQ = LinkedBlockingQueue<Any>(4)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { binderQ.offer(service) }
            override fun onServiceDisconnected(name: ComponentName) { binderQ.offer("disconnected") }
            override fun onBindingDied(name: ComponentName) { binderQ.offer("binding-died") }
            override fun onNullBinding(name: ComponentName) { binderQ.offer("null-binding") }
        }
        val bound = try {
            app.bindService(Intent(ACTION_REGISTER).setPackage(PKG), conn, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            return done(null, "bind-security-exception")
        }
        try {
            if (!bound) return done(null, "bind-refused")
            val b = binderQ.poll(10, TimeUnit.SECONDS) ?: return done(null, "bind-timeout")
            if (b !is IBinder) return done(null, "bind-$b")
            val id = ids.incrementAndGet()
            val replyQ = LinkedBlockingQueue<Message>(4)
            val reply = Messenger(object : Handler(rpcThread.looper) {
                override fun handleMessage(m: Message) {
                    if (m.arg1 == id || m.obj is Intent) replyQ.offer(Message.obtain(m))
                }
            })
            val outer = Bundle()
            outer.putBoolean("oneWay", oneWay)
            outer.putString("pkg", ctx.packageName)
            outer.putBundle("data", Bundle(data).apply { putParcelable("app", selfAuth(ctx)) })
            val msg = Message.obtain()
            msg.what = what
            msg.arg1 = id
            msg.replyTo = reply
            msg.data = outer
            Messenger(b).send(msg)
            val r = replyQ.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return done(null, "reply-timeout")
            (r.obj as? Intent)?.let { i ->
                val ex = i.extras ?: Bundle()
                return done(ex, ex.getString("error")?.let { stripKid(it) }, listOf("obj:" + i.action) + ex.keySet().sorted())
            }
            val d = r.data ?: Bundle()
            d.classLoader = Gms::class.java.classLoader
            val keys = d.keySet().sorted()
            if (d.containsKey("unsupported")) return done(d, "unsupported", keys)
            val inner = d.getBundle("data")
            if (inner == null) return done(d, if (d.getBoolean("ack")) null else "no-data", keys)
            val ik = inner.keySet().sorted()
            return done(inner, inner.getString("error")?.let { stripKid(it) }, keys.map { if (it == "data") "data$ik" else it })
        } catch (e: Exception) {
            return done(null, "bind-" + e.javaClass.simpleName)
        } finally {
            try { app.unbindService(conn) } catch (e: Exception) { /* not bound */ }
        }
    }

    private fun viaBroadcast(ctx: Context, data: Bundle, timeoutMs: Long): RpcResult {
        val t0 = SystemClock.elapsedRealtime()
        val replyQ = LinkedBlockingQueue<Intent>(4)
        val reply = Messenger(object : Handler(rpcThread.looper) {
            override fun handleMessage(m: Message) {
                (m.obj as? Intent)?.let { replyQ.offer(Intent(it)) }
            }
        })
        fun request(action: String): Intent {
            val id = ids.incrementAndGet().toString()
            val i = Intent(action).setPackage(PKG)
            i.putExtras(data)
            i.putExtra("app", selfAuth(ctx))
            i.putExtra("kid", "|ID|$id|")
            i.putExtra("X-kid", "|ID|$id|")
            i.putExtra("google.messenger", reply)
            return i
        }
        ctx.sendBroadcast(request(ACTION_TOKEN_REQUEST))
        var r = replyQ.poll(timeoutMs, TimeUnit.MILLISECONDS)
            ?: return RpcResult(Transport.BROADCAST, null, "reply-timeout", SystemClock.elapsedRealtime() - t0, emptyList())
        val legs = mutableListOf("leg1:" + r.action + r.extras?.keySet()?.sorted())
        // Handshake: Play services answers the broadcast with registration_id=MESSENGER + its own google.messenger;
        // the request is then re-sent through that Messenger (microG InstanceIdRpc.sendRegisterMessageBlocking).
        @Suppress("DEPRECATION")
        val gmsMessenger = r.getParcelableExtra<android.os.Parcelable>("google.messenger") as? Messenger
        if (r.getStringExtra("registration_id") == "MESSENGER" && gmsMessenger != null) {
            val m = Message.obtain()
            m.obj = request(ACTION_REGISTER)
            try {
                gmsMessenger.send(m)
            } catch (e: Exception) {
                return RpcResult(Transport.BROADCAST, null, "messenger-" + e.javaClass.simpleName, SystemClock.elapsedRealtime() - t0, legs)
            }
            r = replyQ.poll(timeoutMs, TimeUnit.MILLISECONDS)
                ?: return RpcResult(Transport.BROADCAST, null, "reply2-timeout", SystemClock.elapsedRealtime() - t0, legs)
            legs.add("leg2:" + r.action + r.extras?.keySet()?.sorted())
        }
        val ex = r.extras ?: Bundle()
        val reg = ex.getString("registration_id")
        val err = ex.getString("error")?.let { stripKid(it) } ?: if (reg == "MESSENGER") "handshake-only" else null
        return RpcResult(Transport.BROADCAST, ex, err, SystemClock.elapsedRealtime() - t0, legs)
    }

    /**
     * Structured replies (microG InstanceIdRpc.handleResponseInternal): "|ID|7|:value" -> "value",
     * "|ID|7|SYNC|…|:value" -> "value", "|ID|7|RST|…" -> "RST" (identity reset). Anything else unchanged.
     */
    fun stripKid(s: String): String {
        if (!s.startsWith("|")) return s
        val parts = s.split('|')
        if (parts.size > 4 && parts[3] == "RST") return "RST"
        return parts.last().removePrefix(":")
    }

    private fun base64Url(b: ByteArray): String =
        Base64.encodeToString(b, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
}
