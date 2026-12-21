package alphaext.trails;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Trail files the rider copied to the bike computer over USB, for "From storage": stock firmware has no picker. */
final class TrailFiles {
    private TrailFiles() {}

    /** The .img and .zip files directly in any of dirs (missing ones skipped), each once, newest first. */
    static List<File> in(List<File> dirs) {
        Set<String> seen = new LinkedHashSet<>();
        List<File> files = new ArrayList<>();
        for (File dir : dirs) {
            File[] all = dir == null ? null : dir.listFiles();
            if (all == null) continue;
            for (File f : all) {
                String name = f.getName().toLowerCase(Locale.ROOT);
                if (!f.isFile() || f.length() == 0 || !(name.endsWith(".img") || name.endsWith(".zip"))) continue;
                if (seen.add(canonical(f))) files.add(f);
            }
        }
        files.sort((a, b) -> a.lastModified() != b.lastModified()
                ? Long.compare(b.lastModified(), a.lastModified())
                : a.getName().compareToIgnoreCase(b.getName()));
        return files;
    }

    /** One list row: "spain.img · 15.7 MB". */
    static String label(File file) {
        return String.format(Locale.ROOT, "%s · %.1f MB", file.getName(), file.length() / 1e6);
    }

    static List<String> labels(List<File> files) {
        List<String> out = new ArrayList<>(files.size());
        for (File f : files) out.add(label(f));
        return out;
    }

    private static String canonical(File f) {
        try {
            return f.getCanonicalPath();
        } catch (IOException e) {
            return f.getAbsolutePath();
        }
    }
}
