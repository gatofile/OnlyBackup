package app.onlybackup;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class StoreTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static File write(File root, String path, String text) throws IOException {
        File file = new File(root, path);
        file.getParentFile().mkdirs();
        Files.writeString(file.toPath(), text);
        return file;
    }

    static int objects(Store store) throws IOException {
        try (var all = Files.walk(new File(store.root, "files").toPath())) { return (int)all.filter(Files::isRegularFile).count(); }
    }

    public static void main(String[] args) throws Exception {
        File temp = Files.createTempDirectory("store").toFile();
        File phone = new File(temp, "phone"), saved = new File(phone, "OnlyBackup");
        write(phone, "DCIM/a.jpg", "picture");
        write(phone, "Download/copy of a.jpg", "picture");
        write(phone, "Music/song.MP3", "song");
        write(phone, "Documents/note.txt", "note");
        write(phone, "Android/data/other/x.txt", "private");
        write(phone, "Pictures/.thumbnails/t.jpg", "small");
        write(phone, "OnlyBackup/own.txt", "own");

        Set<String> skip = Set.of("OnlyBackup", "Android/data");
        List<SharedFiles.Found> found = SharedFiles.find(phone, new boolean[]{true, true, true}, skip, Store.NEVER);
        check(found.size() == 4, "found " + found);
        check(SharedFiles.find(phone, new boolean[]{false, true, false}, skip, Store.NEVER).size() == 1, "music only");
        check(SharedFiles.kind("noending") == SharedFiles.OTHER, "no ending");

        check(SharedFiles.volume(new File("/storage/1A2B-3C4D/Android/data/app.onlybackup/files")).equals(new File("/storage/1A2B-3C4D")), "card");
        File card = new File(temp, "card");
        card.mkdirs();
        check(SharedFiles.base(phone, card, "").equals(phone), "the phone's files stay on the phone");
        check(SharedFiles.base(phone, card, SharedFiles.CARD).equals(card), "back to the card");
        check(SharedFiles.base(phone, null, SharedFiles.CARD).equals(new File(phone, "SD card")), "no card");

        Store store = new Store(saved);
        String first = store.create("20260101-100000");
        List<String> hashes = new ArrayList<>();
        for (SharedFiles.Found file : found) hashes.add(store.keep(file.file(), Store.NEVER));
        check(objects(store) == 3, "the same contents are kept once");
        check(store.ids().isEmpty(), "not done yet");
        try (Writer list = Store.writer(new File(store.backup(first), "files.jsonl"))) {
            for (String hash : hashes) list.write("{\"h\":\"" + hash + "\"}\n");
        }
        write(store.backup(first), Store.DONE, "done");
        check(store.ids().equals(List.of(first)), "listed");

        String second = store.create("20260101-100000");
        check(second.equals(first + "-2"), "own name");
        String extra = store.keep(new ByteArrayInputStream("extra".getBytes(StandardCharsets.UTF_8)), Store.NEVER);
        store.clean();
        check(!store.backup(second).exists(), "interrupted backup removed");
        check(!store.object(extra).exists(), "unused contents removed");
        check(objects(store) == 3, "used contents stay");

        // Restore: missing, identical and different files.
        String note = store.keep(new File(phone, "Documents/note.txt"), Store.NEVER);
        File target = SharedFiles.target(phone, "Documents/note.txt");
        check(SharedFiles.place(store, target, 4, note, Store.NEVER) == null, "already there");
        write(phone, "Documents/note.txt", "changed");
        File beside = SharedFiles.place(store, target, 4, note, Store.NEVER);
        check(beside.getName().equals("note (restored).txt"), beside.getName());
        store.restore(note, beside, Store.NEVER);
        check(Files.readString(beside.toPath()).equals("note"), "restored");
        check(SharedFiles.place(store, target, 4, note, Store.NEVER) == null, "restored once only");

        for (String bad : new String[]{"../x", "/etc/passwd", "a/../../x", "a//b", ""}) {
            try { SharedFiles.target(phone, bad); throw new AssertionError("accepted " + bad); }
            catch (IOException expected) {}
        }

        Files.writeString(store.object(note).toPath(), "damaged");
        try { store.restore(note, new File(phone, "new.txt"), Store.NEVER); throw new AssertionError("damaged copy restored"); }
        catch (IOException expected) {}
        check(!new File(phone, "new.txt").exists(), "nothing left behind");

        try { store.keep(new File(phone, "DCIM/a.jpg"), () -> true); throw new AssertionError("not cancelled"); }
        catch (Store.Cancelled expected) {}

        String third = store.create("20260102-100000");
        write(store.backup(third), Store.DONE, "done");
        store.prune(1);
        check(store.ids().equals(List.of(third)), "newest kept");
        check(objects(store) == 0, "old contents removed");
        Store.delete(temp);
        System.out.println("PASS: store and files");
    }
}
