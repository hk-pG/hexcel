package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class EditSessionTest {
    @Test void confirmedOperationsMatchReferenceSnapshots() throws Exception {
        byte[] initial = {0, 1, 2, 3, 4, 5};
        List<byte[]> snapshots = new ArrayList<>();
        snapshots.add(initial);
        int step = 0;
        Random rng = new Random(202512);
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("test"))) {
            for (int i = 0; i < 2000; i++) {
                switch (rng.nextInt(4)) {
                    case 0 -> {
                        session.undo();
                        if (step > 0) step--;
                    }
                    case 1 -> {
                        session.redo();
                        if (step + 1 < snapshots.size()) step++;
                    }
                    default -> {
                        int index = rng.nextInt(initial.length);
                        byte value = (byte) rng.nextInt(6);
                        session.overwrite(index, value);
                        byte[] next = snapshots.get(step).clone();
                        if (next[index] != value) {
                            next[index] = value;
                            snapshots.subList(++step, snapshots.size()).clear();
                            snapshots.add(next);
                        }
                    }
                }
                for (int n = 0; n < initial.length; n++) {
                    assertEquals(snapshots.get(step)[n], session.get(n));
                    assertEquals(initial[n] != snapshots.get(step)[n], session.changed(n));
                }
                assertEquals(!Arrays.equals(initial, snapshots.get(step)), session.dirty());
            }
        }
    }

    @Test void openAndEditAcrossBlockBoundaryLeaveOriginalIntact(@TempDir Path temp) throws Exception {
        byte[] bytes = new byte[65537];
        bytes[65535] = (byte) 0xff;
        Path path = Files.write(temp.resolve("sample.bin"), bytes);
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.open(path), clipboard)) {
            session.overwrite(65536, (byte) 0x4a);
            session.copyByte(65536);
            assertEquals("4A", clipboard.getData(DataFlavor.stringFlavor));
            assertEquals((byte) 0xff, session.get(65535));
            assertEquals(65536L, session.undo());
            assertFalse(session.dirty());
            session.overwrite(65536, (byte) 0);
            assertEquals(65536L, session.redo());
        }
        assertArrayEquals(bytes, Files.readAllBytes(path));
    }
}
