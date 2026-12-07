package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/* Wakelu 1.0 lane U (test-only): AOSP org.json JSONArray semantics (see JSONException.java for provenance). */
public class JSONArray {
    private final List<Object> values;

    public JSONArray() { values = new ArrayList<>(); }

    public JSONArray(Collection<?> copyFrom) {
        this();
        if (copyFrom != null) for (Object o : copyFrom) values.add(o);
    }

    public JSONArray(JSONTokener readFrom) throws JSONException {
        Object object = readFrom.nextValue();
        if (object instanceof JSONArray) values = ((JSONArray) object).values;
        else throw JSON.typeMismatch(object, "JSONArray");
    }

    public JSONArray(String json) throws JSONException { this(new JSONTokener(json)); }

    public int length() { return values.size(); }

    public JSONArray put(boolean value) { values.add(value); return this; }
    public JSONArray put(double value) throws JSONException { values.add(JSON.checkDouble(value)); return this; }
    public JSONArray put(int value) { values.add(value); return this; }
    public JSONArray put(long value) { values.add(value); return this; }
    public JSONArray put(Object value) { values.add(value); return this; }

    public boolean isNull(int index) { Object value = opt(index); return value == null || value == JSONObject.NULL; }

    public Object get(int index) throws JSONException {
        try {
            Object value = values.get(index);
            if (value == null) throw new JSONException("Value at " + index + " is null.");
            return value;
        } catch (IndexOutOfBoundsException e) {
            throw new JSONException("Index " + index + " out of range [0.." + values.size() + ")");
        }
    }

    public Object opt(int index) {
        if (index < 0 || index >= values.size()) return null;
        return values.get(index);
    }

    public boolean getBoolean(int index) throws JSONException {
        Object object = get(index);
        Boolean result = JSON.toBoolean(object);
        if (result == null) throw JSON.typeMismatch(index, object, "boolean");
        return result;
    }
    public boolean optBoolean(int index) { return optBoolean(index, false); }
    public boolean optBoolean(int index, boolean fallback) { Boolean r = JSON.toBoolean(opt(index)); return r != null ? r : fallback; }

    public int getInt(int index) throws JSONException {
        Object object = get(index);
        Integer result = JSON.toInteger(object);
        if (result == null) throw JSON.typeMismatch(index, object, "int");
        return result;
    }
    public int optInt(int index) { return optInt(index, 0); }
    public int optInt(int index, int fallback) { Integer r = JSON.toInteger(opt(index)); return r != null ? r : fallback; }

    public long getLong(int index) throws JSONException {
        Object object = get(index);
        Long result = JSON.toLong(object);
        if (result == null) throw JSON.typeMismatch(index, object, "long");
        return result;
    }
    public long optLong(int index) { return optLong(index, 0L); }
    public long optLong(int index, long fallback) { Long r = JSON.toLong(opt(index)); return r != null ? r : fallback; }

    public String getString(int index) throws JSONException {
        Object object = get(index);
        String result = JSON.toString(object);
        if (result == null) throw JSON.typeMismatch(index, object, "String");
        return result;
    }
    public String optString(int index) { return optString(index, ""); }
    public String optString(int index, String fallback) { String r = JSON.toString(opt(index)); return r != null ? r : fallback; }

    public JSONArray getJSONArray(int index) throws JSONException {
        Object object = get(index);
        if (object instanceof JSONArray) return (JSONArray) object;
        throw JSON.typeMismatch(index, object, "JSONArray");
    }
    public JSONArray optJSONArray(int index) { Object o = opt(index); return o instanceof JSONArray ? (JSONArray) o : null; }

    public JSONObject getJSONObject(int index) throws JSONException {
        Object object = get(index);
        if (object instanceof JSONObject) return (JSONObject) object;
        throw JSON.typeMismatch(index, object, "JSONObject");
    }
    public JSONObject optJSONObject(int index) { Object o = opt(index); return o instanceof JSONObject ? (JSONObject) o : null; }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder();
        writeTo(sb);
        return sb.toString();
    }

    void writeTo(StringBuilder out) {
        out.append('[');
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(',');
            JSON.write(out, values.get(i));
        }
        out.append(']');
    }
}
