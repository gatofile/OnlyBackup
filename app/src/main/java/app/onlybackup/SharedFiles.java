package app.onlybackup;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Which of the phone's own files go into a backup, and where they go back. Android-free. */
final class SharedFiles {
    static final int PHOTOS = 0, MUSIC = 1, OTHER = 2;

    private static final Set<String> PICTURE = Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "dng",
        "raw", "cr2", "nef", "arw", "mp4", "mkv", "mov", "avi", "webm", "3gp", "3g2", "m4v", "ts", "mpg", "mpeg", "wmv", "flv", "svg");
    private static final Set<String> SOUND = Set.of("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "amr", "mid", "midi", "wma", "m4b");

    static int kind(String name) {
        String end = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return PICTURE.contains(end) ? PHOTOS : SOUND.contains(end) ? MUSIC : OTHER;
    }

    /** How a saved list marks a file of the memory card. */
    static final String CARD = "sd";

    /** The top of the storage that holds an app's own folder, /storage/XXXX/Android/data/app/files. */
    static File volume(File own) {
        for (File folder = own; folder != null; folder = folder.getParentFile())
            if (folder.getName().equals("Android")) return folder.getParentFile();
        return null;
    }

    /** Where the files of a volume go back. Without a card to write to, they go in a folder on the phone. */
    static File base(File phone, File card, String volume) {
        if (!volume.equals(CARD)) return phone;
        return card != null && card.canWrite() ? card : new File(phone, "SD card");
    }

    record Found(File file, String path, long size, long time) {}

    /**
     * Every file under root of the wanted kinds. skip holds paths relative to root that stay out:
     * the backup folder itself, and what Android does not let apps read.
     */
    static List<Found> find(File root, boolean[] wanted, Set<String> skip, Store.Cancel cancel) throws IOException {
        List<Found> found = new ArrayList<>();
        ArrayDeque<String> folders = new ArrayDeque<>();
        folders.add("");
        while (!folders.isEmpty()) {
            if (cancel.cancelled()) throw new Store.Cancelled();
            String folder = folders.removeFirst();
            File[] inside = (folder.isEmpty() ? root : new File(root, folder)).listFiles();
            if (inside == null) continue;
            for (File one : inside) {
                String path = folder.isEmpty() ? one.getName() : folder + "/" + one.getName();
                if (skip.contains(path) || java.nio.file.Files.isSymbolicLink(one.toPath())) continue;
                if (one.isDirectory()) folders.add(path);
                // Thumbnails are made again by the gallery.
                else if (one.isFile() && wanted[kind(one.getName())] && !path.contains(".thumbnails/"))
                    found.add(new Found(one, path, one.length(), one.lastModified()));
            }
        }
        return found;
    }

    /** Where a saved path goes; refuses one that would leave root. */
    static File target(File root, String path) throws IOException {
        if (path.isEmpty() || path.startsWith("/")) throw new IOException("Bad path");
        for (String part : path.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\0') >= 0) throw new IOException("Bad path");
        return new File(root, path);
    }

    /**
     * Where to write the saved file: null when the phone has it already. A different file of the same name
     * stays as it is, and the saved one goes beside it.
     */
    static File place(Store store, File target, long size, String hash, Store.Cancel cancel) throws IOException {
        File candidate = target;
        String name = target.getName();
        int dot = name.lastIndexOf('.');
        for (int n = 1; candidate.exists(); n++) {
            if (candidate.isFile() && candidate.length() == size) {
                try (java.io.InputStream input = new java.io.FileInputStream(candidate)) {
                    if (Store.copy(input, null, cancel).equals(hash)) return null;
                }
            }
            String mark = n == 1 ? " (restored)" : " (restored " + n + ")";
            candidate = new File(target.getParentFile(), dot > 0 ? name.substring(0, dot) + mark + name.substring(dot) : name + mark);
        }
        return candidate;
    }

    private SharedFiles() {}
}
