package app.onlybackup;

import android.content.ContentValues;
import android.database.Cursor;
import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;

/** Rows of Android's databases as JSON and back. */
final class Rows {
    static JSONObject read(Cursor cursor) throws JSONException {
        JSONObject row = new JSONObject();
        for (int i = 0; i < cursor.getColumnCount(); i++) {
            String name = cursor.getColumnName(i);
            switch (cursor.getType(i)) {
                case Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(i));
                case Cursor.FIELD_TYPE_FLOAT -> row.put(name, cursor.getDouble(i));
                case Cursor.FIELD_TYPE_STRING -> row.put(name, cursor.getString(i));
                case Cursor.FIELD_TYPE_BLOB -> row.put(name, new JSONObject().put("b64", Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP)));
                default -> {}
            }
        }
        return row;
    }

    static ContentValues values(JSONObject row, String... columns) throws JSONException {
        ContentValues values = new ContentValues();
        for (String column : columns) {
            Object value = row.opt(column);
            if (value instanceof Integer || value instanceof Long) values.put(column, ((Number)value).longValue());
            else if (value instanceof Number) values.put(column, ((Number)value).doubleValue());
            else if (value instanceof String) values.put(column, (String)value);
            else if (value instanceof JSONObject) values.put(column, Base64.decode(((JSONObject)value).getString("b64"), Base64.NO_WRAP));
        }
        return values;
    }

    private Rows() {}
}
