package app.onlybackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * The backup folder. Every file is kept once, named after its SHA-256, and each backup lists what it holds:
 *   files/ab/abcd...        the contents
 *   backups/ID/name.jsonl   one entry per line
 *   backups/ID/done.txt     written last: a backup without it was interrupted and does not count
 * Android-free, so that the tests can run it.
 */
final class Store {
    static final String DONE = "done.txt";
    final File root;

    Store(File root) { this.root = root; }

    /** Stops a long copy. */
    interface Cancel { boolean cancelled(); }
    static final class Cancelled extends IOException { Cancelled() { super("Cancelled"); } }
    static final Cancel NEVER = () -> false;

    File backups() { return new File(root, "backups"); }
    File backup(String id) { return new File(backups(), id); }
    private File objects() { return new File(root, "files"); }

    File object(String hash) {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Not a hash");
        return new File(new File(objects(), hash.substring(0, 2)), hash);
    }

    void prepare() throws IOException {
        folder(backups());
        folder(objects());
        // So that the gallery does not show every photo twice.
        File hidden = new File(root, ".nomedia");
        if (!hidden.exists() && !hidden.createNewFile() && !hidden.exists()) throw new IOException("Cannot write to " + root);
    }

    static void folder(File folder) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("Cannot create " + folder);
    }

    /** Complete backups, newest first. */
    List<String> ids() {
        List<String> ids = new ArrayList<>();
        File[] found = backups().listFiles();
        if (found != null) for (File one : found) if (new File(one, DONE).isFile()) ids.add(one.getName());
        ids.sort(Collections.reverseOrder());
        return ids;
    }

    /** A new, empty backup named after the time. */
    String create(String time) throws IOException {
        prepare();
        String id = time;
        for (int n = 2; backup(id).exists(); n++) id = time + "-" + n;
        folder(backup(id));
        return id;
    }

    /** Keeps the contents of a file and answers their name. */
    String keep(File source, Cancel cancel) throws IOException {
        try (InputStream input = new FileInputStream(source)) { return keep(input, cancel); }
    }

    String keep(InputStream input, Cancel cancel) throws IOException {
        folder(objects());
        File temporary = File.createTempFile("new", ".part", objects());
        try {
            String hash;
            try (OutputStream output = new FileOutputStream(temporary)) { hash = copy(input, output, cancel); }
            File target = object(hash);
            if (!target.isFile() || target.length() != temporary.length()) {
                folder(target.getParentFile());
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return hash;
        } finally { temporary.delete(); }
    }

    /** Puts contents back in a file, and only if they are still what was saved. */
    void restore(String hash, File target, Cancel cancel) throws IOException {
        folder(target.getParentFile());
        File temporary = File.createTempFile("restore", ".part", target.getParentFile());
        try {
            try (InputStream input = new FileInputStream(object(hash)); OutputStream output = new FileOutputStream(temporary)) {
                if (!copy(input, output, cancel).equals(hash)) throw new IOException("The saved copy is damaged");
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally { temporary.delete(); }
    }

    static String copy(InputStream input, OutputStream output, Cancel cancel) throws IOException {
        MessageDigest digest = sha();
        byte[] buffer = new byte[128 * 1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (cancel.cancelled()) throw new Cancelled();
            digest.update(buffer, 0, count);
            if (output != null) output.write(buffer, 0, count);
        }
        StringBuilder hash = new StringBuilder(64);
        for (byte b : digest.digest()) hash.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return hash.toString();
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static BufferedWriter writer(File file) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
    }

    static List<String> lines(File file) throws IOException {
        return file.isFile() ? Files.readAllLines(file.toPath(), StandardCharsets.UTF_8) : new ArrayList<>();
    }

    static void delete(File file) {
        File[] inside = Files.isSymbolicLink(file.toPath()) ? null : file.listFiles();
        if (inside != null) for (File one : inside) delete(one);
        file.delete();
    }

    /**
     * Removes interrupted backups and the contents that no backup names any more.
     * Every 64-digit name in any list of a backup counts as used. Returns the bytes freed.
     */
    long clean() throws IOException {
        File[] found = backups().listFiles();
        if (found != null) for (File one : found) if (!new File(one, DONE).isFile()) delete(one);
        Set<String> used = new HashSet<>();
        java.util.regex.Pattern hash = java.util.regex.Pattern.compile("\"([a-f0-9]{64})\"");
        for (String id : ids()) {
            File[] lists = backup(id).listFiles();
            if (lists == null) throw new IOException("Cannot read backup " + id);
            for (File list : lists) try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(list), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    java.util.regex.Matcher match = hash.matcher(line);
                    while (match.find()) used.add(match.group(1));
                }
            }
        }
        long freed = 0;
        File[] parts = objects().listFiles();
        if (parts != null) for (File part : parts) {
            File[] inside = part.isDirectory() ? part.listFiles() : new File[]{part};
            if (inside != null) for (File one : inside) if (!used.contains(one.getName())) {
                long size = one.length();
                if (one.delete()) freed += size;
            }
            if (part.isDirectory()) part.delete();
        }
        return freed;
    }

    void deleteBackup(String id) throws IOException {
        // Without its mark it no longer counts, also if deleting is interrupted.
        new File(backup(id), DONE).delete();
        delete(backup(id));
        clean();
    }

    /** Keeps the newest ones; keep = 0 keeps everything. */
    void prune(int keep) throws IOException {
        List<String> ids = ids();
        if (keep > 0) for (int i = keep; i < ids.size(); i++) {
            new File(backup(ids.get(i)), DONE).delete();
            delete(backup(ids.get(i)));
        }
        clean();
    }
}
