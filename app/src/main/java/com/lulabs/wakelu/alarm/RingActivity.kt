package com.lulabs.wakelu.alarm

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.lulabs.wakelu.R
import com.lulabs.wakelu.data.AlarmRepo
import com.lulabs.wakelu.data.Store
import com.lulabs.wakelu.engine.RingKind
import com.lulabs.wakelu.engine.RingOutcome
import com.lulabs.wakelu.util.Fmt
import java.time.LocalDate
import java.time.LocalTime

/*
 * The ringing screen (lane B): shown over the lock screen (never dismisses the keyguard), big current time, label,
 * late / series / test / silent notes, big Snooze, swipe-to-dismiss handle, "Turn off the rest" for a series.
 * Follows the ring queue: when the head changes it shows the next alarm, when the queue is empty it closes.
 * Back is blocked; volume keys follow Settings (snooze / dismiss / nothing).
 */
class RingActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }
    private var key: String? = null
    private var backCb: Any? = null
    private lateinit var time: TextView
    private lateinit var ampm: TextView
    private lateinit var ampmTop: TextView
    private lateinit var date: TextView
    private lateinit var label: TextView
    private lateinit var note: TextView
    private lateinit var note2: TextView
    private lateinit var snooze: Button
    private lateinit var rest: Button
    private lateinit var handle: DismissHandleView
    private val tick = object : Runnable {
        override fun run() { showClock(); handler.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 50) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.ring_activity)
        time = findViewById(R.id.ring_time)
        ampm = findViewById(R.id.ring_ampm)
        ampmTop = findViewById(R.id.ring_ampm_top)
        date = findViewById(R.id.ring_date)
        label = findViewById(R.id.ring_label)
        note = findViewById(R.id.ring_note)
        note2 = findViewById(R.id.ring_note2)
        snooze = findViewById(R.id.ring_snooze)
        rest = findViewById(R.id.ring_rest)
        handle = findViewById(R.id.ring_dismiss)
        snooze.setOnClickListener { act(RingOutcome.SNOOZE) }
        rest.setOnClickListener { act(RingOutcome.DISMISS_STOP_SERIES) }
        handle.onDismiss = { act(RingOutcome.DISMISS) }
        handle.onSnooze = { act(RingOutcome.SNOOZE) }
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = android.window.OnBackInvokedCallback { /* blocked while ringing */ }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            backCb = cb
        }
    }

    override fun onStart() {
        super.onStart()
        Ringer.addListener(listener)
        AlarmRepo.addListener(listener)
        refresh()
        handler.post(tick)
        // Visible now, so a foreground-service start is allowed: recover from a fallback ring.
        Ringer.retryService(this)
        // QA EMU vc3 B14: the screen is showing, so swap the heads-up ringing notification for the quiet one.
        showing = true
        Ringer.service?.refreshNotification()
    }

    override fun onStop() {
        Ringer.removeListener(listener)
        AlarmRepo.removeListener(listener)
        handler.removeCallbacks(tick)
        showing = false
        // B14: the user left the ring screen while it still rings (Home, another app) -> heads-up + full-screen
        // intent again. Not when finishing (resolved) or when the screen just went off (it shows again on wake).
        val interactive = try { getSystemService(android.os.PowerManager::class.java)?.isInteractive != false } catch (e: Exception) { true }
        if (!isFinishing && interactive) Ringer.service?.refreshNotification()
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) (backCb as? android.window.OnBackInvokedCallback)?.let {
            try { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } catch (e: Exception) { }
        }
        super.onDestroy()
    }

    @Deprecated("Back is blocked while an alarm rings")
    override fun onBackPressed() { /* blocked while ringing */ }

    private fun showClock() {
        val now = LocalTime.now()
        time.text = Fmt.time(this, now.hour, now.minute)
        val ap = Fmt.amPm(this, now.hour)
        val first = Fmt.amPmFirst(this)
        ampmTop.text = ap; ampm.text = ap
        ampmTop.visibility = if (ap != null && first) View.VISIBLE else View.GONE
        ampm.visibility = if (ap != null && !first) View.VISIBLE else View.GONE
        date.text = Fmt.dateMedium(this, LocalDate.now())
    }

    private fun refresh() {
        if (isFinishing) return
        val info = Ringer.head(this)
        if (info == null) { finishAndRemoveTask(); return }
        key = info.ar.key
        val a = info.alarm
        showClock()
        label.text = when {
            a == null -> getString(R.string.ring_default_label)
            a.isTest -> getString(R.string.ring_test_label)
            a.label.isNotBlank() -> a.label
            else -> getString(R.string.ring_default_label)
        }
        // R2-N4: an unnamed alarm shows no "Alarm" headline (the date line moves up)
        label.visibility = if (a != null && !a.isTest && a.label.isBlank()) View.GONE else View.VISIBLE
        note.visibility = if (info.lateMin > 0) View.VISIBLE else View.GONE
        note.text = if (info.lateMin > 0) getString(R.string.ring_late, info.lateMin) else ""
        val notes = ArrayList<String>()
        val s = a?.series
        if (info.ar.ring.kind == RingKind.WAKE_CHECK) notes.add(getString(R.string.x02a_ring_wake_note))   // 0.2
        if (s != null && info.ar.ring.kind != RingKind.SNOOZE && info.ar.ring.kind != RingKind.WAKE_CHECK) notes.add(getString(R.string.ring_series, info.ar.ring.index + 1, s.count + 1))
        if (info.ar.ring.kind == RingKind.SNOOZE) notes.add(getString(R.string.ring_snoozed_note))
        if (a?.isTest == true) notes.add(getString(R.string.ring_test_note))
        if (a != null && a.volume <= 0) notes.add(getString(R.string.ring_silent_note))
        if (info.queued > 0) notes.add(getString(R.string.ring_queued_note))
        note2.text = notes.joinToString("\n")
        note2.visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
        val min = a?.snoozeMin ?: 0
        snooze.visibility = if (info.canSnooze) View.VISIBLE else View.GONE
        snooze.text = getString(R.string.ring_snooze, min)
        handle.snoozeLabel = if (info.canSnooze) snooze.text.toString() else null
        rest.visibility = if (info.restLeft > 0) View.VISIBLE else View.GONE
        rest.text = getString(R.string.ring_rest, info.restLeft)
    }

    private fun act(outcome: RingOutcome) {
        val k = key ?: return
        val id = Ringer.head(this)?.alarm?.id ?: 0L
        val done = Ringer.resolve(this, k, outcome, why = "ring screen")
        if (done && outcome == RingOutcome.SNOOZE) {
            val until = Store.read(this).state(id).snoozeUntil
            if (until > System.currentTimeMillis()) {
                Toast.makeText(applicationContext, getString(R.string.ring_snoozed_toast, Fmt.timeFull(this, until)), Toast.LENGTH_SHORT).show()
            }
        }
        refresh()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) when (Store.read(this).settings.volumeKeys) {
                // R1 S1: a snooze key never turns into a dismiss. With snooze off or used up the key is just eaten
                // and the alarm keeps ringing.
                0 -> if (try { Ringer.head(this)?.canSnooze == true } catch (t: Throwable) { false }) act(RingOutcome.SNOOZE)
                1 -> act(RingOutcome.DISMISS)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) true else super.onKeyUp(keyCode, event)

    companion object {
        /** True while the ring screen is started (visible); RingService posts the quiet notification then (B14). */
        @Volatile var showing = false
    }
}
