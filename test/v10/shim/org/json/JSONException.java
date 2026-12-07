package org.json;

/*
 * Wakelu 1.0 lane U (test-only): JVM stand-in for Android's org.json (android.jar ships stubs that throw "Stub!").
 * Re-implemented from the documented behaviour of AOSP libcore's org.json (Apache-2.0): same class shapes, same
 * coercions (JSON.toInteger / toLong / toBoolean / toString), LinkedHashMap key order, compact toString with '/'
 * escaped. NOT the device's code: the named gap is recorded in record.md; the device upgrade chain
 * (0.1.1->0.2->0.3->0.4 installs over real data) covers the real parser.
 */
public class JSONException extends Exception {
    public JSONException(String s) { super(s); }
}
