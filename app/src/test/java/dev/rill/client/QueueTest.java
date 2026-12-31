package dev.rill.client;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class QueueTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private Transfer sample() {
    Transfer t = new Transfer();
    t.title = "Collection";
    t.v1 = "0123456789abcdef0123456789abcdef01234567";
    t.v2 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    t.count = 3;
    t.parts =
        Arrays.asList(
            new Transfer.Part(0, "Folder/a.txt", 20), new Transfer.Part(2, "Folder/b.txt", 80));
    BitSet mask = new BitSet();
    mask.set(0, 3);
    t.select(mask);
    return t;
  }

  @Test
  public void ignoresPaddingAndRejectsEmptySelection() {
    Transfer t = sample();
    assertFalse(t.selected.get(1));
    BitSet empty = new BitSet();
    empty.set(1);
    assertThrows(IllegalArgumentException.class, () -> t.select(empty));
    assertEquals(100, t.total);
    assertEquals(2, t.selected.cardinality());
  }

  @Test
  public void inputLimitAndEmptyInput() throws Exception {
    assertArrayEquals(new byte[] {7}, Store.bounded(new ByteArrayInputStream(new byte[] {7}), 1));
    assertThrows(IOException.class, () -> Store.bounded(new ByteArrayInputStream(new byte[7]), 6));
    assertThrows(IOException.class, () -> Store.bounded(new ByteArrayInputStream(new byte[0]), 1));
  }

  @Test
  public void pathValidation() throws IOException {
    for (String s :
        new String[] {
          "", "../notes", "/a/b", "folder//a", "folder/./b", "a\\b", "a/../b", "a\0b"
        }) {
      assertThrows(s, IOException.class, () -> Store.validate(s));
    }
    Store.validate("資料/notes.txt");
  }

  @Test
  public void recoverOtherJobsWhenOneIsCorrupt() throws Exception {
    Store store = new Store(tmp.getRoot());
    Transfer t = sample();
    t.active = true;
    t.sequential = true;
    t.done = 72;
    store.save(t);
    t.done = 79;
    store.save(t);
    Store.put(new File(tmp.getRoot(), "queue/" + UUID.randomUUID() + ".job"), new byte[] {3});
    List<String> warnings = new ArrayList<>();
    List<Transfer> list = store.load(warnings);
    assertEquals(1, warnings.size());
    assertEquals(1, list.size());
    Transfer copy = list.get(0);
    assertEquals(t.id, copy.id);
    assertEquals(79, copy.done);
    assertTrue(copy.active && copy.sequential);
    assertEquals(100, copy.total);
    assertEquals(t.selected, copy.selected);
  }

  @Test
  public void overlapByEitherHash() {
    Transfer t = sample(), other = t.copy();
    other.v1 = "";
    assertTrue(t.matches(other));
    other.v1 = t.v1;
    other.v2 = "";
    assertTrue(t.matches(other));
    assertFalse(new Transfer().matches(new Transfer()));
  }

  @Test
  public void snapshotAndCompletionBoundary() {
    Transfer t = sample();
    t.copy().selected.clear();
    assertEquals(2, t.selected.cardinality());
    t.done = 100;
    assertEquals(99, t.percent());
    t.complete = true;
    assertEquals(100, t.percent());
  }

  @Test
  public void rejectIncompleteFilesAndLinks() throws IOException {
    Store store = new Store(tmp.getRoot());
    Transfer t = sample();
    Transfer.Part p = t.parts.get(0);
    File f = new File(store.data(t), p.path);
    Files.createDirectories(f.getParentFile().toPath());
    Store.put(f, new byte[20]);
    assertThrows(IOException.class, () -> store.ready(t, p));
    t.complete = true;
    assertEquals(f, store.ready(t, p));
    File other = tmp.newFile();
    Store.put(other, new byte[20]);
    Files.delete(f.toPath());
    Files.createSymbolicLink(f.toPath(), other.toPath());
    assertThrows(IOException.class, () -> store.ready(t, p));
    store.delete(t);
    assertTrue(other.exists());
    assertFalse(store.data(t).exists());
  }

  @Test
  public void unitsAndEta() {
    assertEquals("1.0 MiB/s", Transfer.rate(1024 * 1024));
    Transfer t = sample();
    assertEquals("—", t.eta());
    t.down = 1;
    assertEquals("1 min", t.eta());
    t.done = 60;
    assertEquals("< 1 min", t.eta());
  }
}
