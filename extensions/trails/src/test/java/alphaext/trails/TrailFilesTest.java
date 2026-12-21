package alphaext.trails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TrailFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File file(File dir, String name, int bytes, long modified) throws IOException {
        File f = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[bytes]);
        }
        assertTrue(f.setLastModified(modified));
        return f;
    }

    private List<File> in(File... dirs) {
        return TrailFiles.in(Arrays.asList(dirs));
    }

    @Test
    public void listsTrailFilesFromEveryFolderNewestFirst() throws IOException {
        File download = tmp.newFolder("Download");
        File documents = tmp.newFolder("Documents");
        file(download, "old.img", 10, 1_000_000_000_000L);
        file(documents, "new.ZIP", 10, 1_700_000_000_000L);
        file(download, "middle.IMG", 10, 1_500_000_000_000L);
        List<File> files = in(download, documents);
        assertEquals(3, files.size());
        assertEquals("new.ZIP", files.get(0).getName());
        assertEquals("middle.IMG", files.get(1).getName());
        assertEquals("old.img", files.get(2).getName());
    }

    @Test
    public void leavesOutOtherFilesEmptyFilesAndSubfolders() throws IOException {
        File root = tmp.getRoot();
        file(root, "notes.txt", 10, 1_000_000_000_000L);
        file(root, "empty.img", 0, 1_000_000_000_000L);
        File folder = tmp.newFolder("folder.img");
        file(folder, "inside.img", 10, 1_000_000_000_000L);
        file(root, "trails.img", 10, 1_000_000_000_000L);
        List<File> files = in(root);
        assertEquals(1, files.size());
        assertEquals("trails.img", files.get(0).getName());
    }

    @Test
    public void aFolderListedTwiceShowsItsFilesOnce() throws IOException {
        File download = tmp.newFolder("Download");
        file(download, "trails.img", 10, 1_000_000_000_000L);
        assertEquals(1, in(download, new File(tmp.getRoot(), "./Download")).size());
    }

    @Test
    public void sameTimeSortsByName() throws IOException {
        file(tmp.getRoot(), "b.img", 10, 1_000_000_000_000L);
        file(tmp.getRoot(), "A.img", 10, 1_000_000_000_000L);
        assertEquals("A.img", in(tmp.getRoot()).get(0).getName());
    }

    @Test
    public void missingOrUnreadableFoldersListNothing() {
        assertTrue(in(new File(tmp.getRoot(), "missing"), null).isEmpty());
        assertTrue(TrailFiles.in(Collections.emptyList()).isEmpty());
    }

    @Test
    public void labelShowsNameAndSize() throws IOException {
        assertEquals("region.img · 1.5 MB",
                TrailFiles.label(file(tmp.getRoot(), "region.img", 1_500_000, 1_000_000_000_000L)));
    }
}
