package org.json;

/* Wakelu 1.0 lane U (test-only): AOSP org.json coercion rules (see JSONException.java for provenance). */
class JSON {
    static double checkDouble(double d) throws JSONException {
        if (Double.isInfinite(d) || Double.isNaN(d)) throw new JSONException("Forbidden numeric value: " + d);
        return d;
    }

    static Boolean toBoolean(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof String) {
            String s = (String) value;
            if ("true".equalsIgnoreCase(s)) return true;
            if ("false".equalsIgnoreCase(s)) return false;
        }
        return null;
    }

    static Double toDouble(Object value) {
        if (value instanceof Double) return (Double) value;
        if (value instanceof Number) return ((Number) value).doubleValue();
        if (value instanceof String) {
            try { return Double.valueOf((String) value); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    static Integer toInteger(Object value) {
        if (value instanceof Integer) return (Integer) value;
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof String) {
            try { return (int) Double.parseDouble((String) value); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    static Long toLong(Object value) {
        if (value instanceof Long) return (Long) value;
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) {
            try { return (long) Double.parseDouble((String) value); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    static String toString(Object value) {
        if (value instanceof String) return (String) value;
        if (value != null) return String.valueOf(value);
        return null;
    }

    static JSONException typeMismatch(Object indexOrName, Object actual, String requiredType) {
        if (actual == null) return new JSONException("Value at " + indexOrName + " is null.");
        return new JSONException("Value " + actual + " at " + indexOrName + " of type " + actual.getClass().getName()
                + " cannot be converted to " + requiredType);
    }

    static JSONException typeMismatch(Object actual, String requiredType) {
        if (actual == null) return new JSONException("Value is null.");
        return new JSONException("Value " + actual + " of type " + actual.getClass().getName()
                + " cannot be converted to " + requiredType);
    }

    /* AOSP JSONStringer (compact form only: Wakelu's store uses toString() with no indent). */
    static void write(StringBuilder out, Object value) {
        if (value instanceof JSONObject) { ((JSONObject) value).writeTo(out); return; }
        if (value instanceof JSONArray) { ((JSONArray) value).writeTo(out); return; }
        if (value == null || value instanceof Boolean || value == JSONObject.NULL) { out.append(value); return; }
        if (value instanceof Number) {
            try { out.append(JSONObject.numberToString((Number) value)); } catch (JSONException e) { throw new IllegalStateException(e); }
            return;
        }
        string(out, value.toString());
    }

    static void string(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0, n = value.length(); i < n; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': case '\\': case '/': out.append('\\').append(c); break;
                case '\t': out.append("\\t"); break;
                case '\b': out.append("\\b"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if (c <= 0x1F) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
    }
}
