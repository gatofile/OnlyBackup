package app.onlybackup;

import android.content.Context;
import java.util.*;
import org.json.*;

/**
 * What came of the last restore, kept until it is closed: Android may close the app while the messaging app is
 * switched back, and what was not restored must still be told.
 */
final class LastRestore {
    private static final String KEY = "lastRestore";

    static void save(Context context, Job job) {
        try {
            Choices.saved(context).edit().putString(KEY, new JSONObject().put("id", job.id).put("failure", job.failure)
                .put("kinds", names(job.kinds)).put("counts", counts(job.counts)).put("already", counts(job.already))
                .put("problems", new JSONArray(new ArrayList<>(job.problems))).toString()).apply();
        } catch (JSONException error) { EventLog.w("OnlyBackup", "Cannot keep the result", error); }
    }

    /** The finished job as it was, or null. */
    static Job load(Context context) {
        String text = Choices.saved(context).getString(KEY, null);
        if (text == null) return null;
        try {
            JSONObject saved = new JSONObject(text);
            List<Kind> kinds = new ArrayList<>();
            JSONArray names = saved.getJSONArray("kinds");
            for (int i = 0; i < names.length(); i++) kinds.add(Kind.valueOf(names.getString(i)));
            Job job = new Job(true, kinds, saved.getString("id"));
            job.failure = saved.has("failure") ? saved.getString("failure") : null;
            for (Kind kind : Kind.values()) {
                if (saved.getJSONObject("counts").has(kind.name())) job.counts.put(kind, saved.getJSONObject("counts").getInt(kind.name()));
                if (saved.getJSONObject("already").has(kind.name())) job.already.put(kind, saved.getJSONObject("already").getInt(kind.name()));
            }
            JSONArray problems = saved.getJSONArray("problems");
            for (int i = 0; i < problems.length(); i++) job.problems.add(problems.getString(i));
            job.finished = true;
            return job;
        } catch (JSONException | IllegalArgumentException damaged) { return null; }
    }

    static void forget(Context context) { Choices.saved(context).edit().remove(KEY).apply(); }

    private static JSONArray names(List<Kind> kinds) {
        JSONArray names = new JSONArray();
        for (Kind kind : kinds) names.put(kind.name());
        return names;
    }

    private static JSONObject counts(Map<Kind, Integer> counts) throws JSONException {
        JSONObject saved = new JSONObject();
        synchronized (counts) {
            for (Map.Entry<Kind, Integer> one : counts.entrySet()) saved.put(one.getKey().name(), one.getValue());
        }
        return saved;
    }

    private LastRestore() {}
}
