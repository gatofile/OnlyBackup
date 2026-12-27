package app.onlybackup;

import java.util.*;

/** One backup or restore while it runs, and what came of it. The screen reads it; the work fills it in. */
final class Job implements Store.Cancel {
    final boolean restoring;
    final List<Kind> kinds;
    volatile String step = "Getting ready…";
    volatile int done, total;
    volatile boolean cancel, finished;
    /** Why it stopped as a whole, or null. */
    volatile String failure;
    final Map<Kind, Integer> counts = Collections.synchronizedMap(new EnumMap<>(Kind.class));
    /** What a restore left alone because the phone has it. */
    final Map<Kind, Integer> already = Collections.synchronizedMap(new EnumMap<>(Kind.class));
    final List<String> problems = Collections.synchronizedList(new ArrayList<>());
    volatile String id;

    Job(boolean restoring, List<Kind> kinds, String id) { this.restoring = restoring; this.kinds = kinds; this.id = id; }

    @Override public boolean cancelled() { return cancel; }

    void check() throws Store.Cancelled { if (cancel) throw new Store.Cancelled(); }

    void start(String step, int total) { this.step = step; this.done = 0; this.total = total; }

    void count(Kind kind) { counts.merge(kind, 1, Integer::sum); }

    void skip(Kind kind) { already.merge(kind, 1, Integer::sum); }

    /** One thing that did not work; the rest goes on. No names of files or people in the log. */
    void problem(Kind kind, String what, Exception error) {
        if (problems.size() < 200) problems.add(Texts.t(kind.title) + ": " + Texts.t(what));
        EventLog.w("OnlyBackup", "Problem in " + kind, error);
    }
}
