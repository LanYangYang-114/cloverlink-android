package top.lyyweb.cloverlink;

import org.json.JSONException;
import org.json.JSONObject;

final class State {
    private State() {}
    static JSONObject obj(Object... pairs) {
        JSONObject value = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(value, (String) pairs[i], pairs[i + 1]);
        return value;
    }
    static void put(JSONObject object, String key, Object value) {
        try { object.put(key, value); }
        catch (JSONException ex) { throw new IllegalArgumentException(key, ex); }
    }
}
