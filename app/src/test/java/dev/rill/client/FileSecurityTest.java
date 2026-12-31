package dev.rill.client;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.BitSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FileSecurityTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void blocksDangerousExtensionsCaseInsensitively() {
    for (String path :
        new String[] {
          "installer.APK",
          "setup/program.exe",
          "scripts/run.bat",
          "payload.ps1",
          "shortcut.lnk",
          "helper.sh",
          "libnative.so"
        }) {
      FileSecurity.Assessment result = FileSecurity.assessPath(path);
      assertEquals(path, FileSecurity.Risk.BLOCKED, result.risk());
    }
  }

  @Test
  public void blocksDoubleExtensionMasquerading() {
    FileSecurity.Assessment exe = FileSecurity.assessPath("movie.mp4.exe");
    assertEquals(FileSecurity.Risk.BLOCKED, exe.risk());
    assertEquals("DOUBLE_EXTENSION", exe.ruleId());

    FileSecurity.Assessment apk = FileSecurity.assessPath("manual.pdf.apk");
    assertEquals(FileSecurity.Risk.BLOCKED, apk.risk());
    assertEquals("DOUBLE_EXTENSION", apk.ruleId());
  }

  @Test
  public void blocksBidiAndInvisibleSpoofing() {
    FileSecurity.Assessment rlo = FileSecurity.assessPath("invoice_\u202egpj.exe");
    assertEquals(FileSecurity.Risk.BLOCKED, rlo.risk());
    assertEquals("BIDI_SPOOF", rlo.ruleId());

    FileSecurity.Assessment zwsp = FileSecurity.assessPath("doc\u200B.txt");
    assertEquals(FileSecurity.Risk.BLOCKED, zwsp.risk());
    assertEquals("BIDI_SPOOF", zwsp.ruleId());
  }

  @Test
  public void flagsSuspiciousAndAllowsSafeFiles() {
    assertEquals(FileSecurity.Risk.SUSPICIOUS, FileSecurity.assessPath("report.docm").risk());
    assertEquals(FileSecurity.Risk.SUSPICIOUS, FileSecurity.assessPath("disk.iso").risk());
    assertEquals(FileSecurity.Risk.SUSPICIOUS, FileSecurity.assessPath("page.html").risk());

    for (String safe :
        new String[] {
          "Collection/sample.bin",
          "Collection/note.txt",
          "movie.mp4",
          "album/track01.flac",
          "archive.zip",
          "book.pdf"
        }) {
      assertEquals(safe, FileSecurity.Risk.SAFE, FileSecurity.assessPath(safe).risk());
    }
  }

  @Test
  public void detectsDisguisedMagicBytes() throws IOException {
    File pe = tmp.newFile("video.mp4");
    Store.put(pe, new byte[] {0x4D, 0x5A, 0x00, 0x00, 0x01});
    assertEquals("MAGIC_PE", FileSecurity.verifyMagicBytes(pe, "video.mp4").ruleId());

    File elf = tmp.newFile("photo.jpg");
    Store.put(elf, new byte[] {0x7F, 'E', 'L', 'F', 0x02});
    assertEquals("MAGIC_ELF", FileSecurity.verifyMagicBytes(elf, "photo.jpg").ruleId());

    File dex = tmp.newFile("data.bin");
    Store.put(dex, new byte[] {'d', 'e', 'x', '\n', 0x30, 0x33, 0x35});
    assertEquals("MAGIC_DEX", FileSecurity.verifyMagicBytes(dex, "data.bin").ruleId());

    File lnk = tmp.newFile("readme.pdf");
    Store.put(lnk, new byte[] {0x4C, 0x00, 0x00, 0x00, 0x01, 0x14, 0x02, 0x00});
    assertEquals("MAGIC_LNK", FileSecurity.verifyMagicBytes(lnk, "readme.pdf").ruleId());

    File script = tmp.newFile("clip.mkv");
    Store.put(script, "#!/bin/sh\necho hi\n".getBytes(StandardCharsets.UTF_8));
    assertEquals("MAGIC_SCRIPT", FileSecurity.verifyMagicBytes(script, "clip.mkv").ruleId());

    File disguisedApk = tmp.newFile("trailer.mp4");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(disguisedApk))) {
      zos.putNextEntry(new ZipEntry("AndroidManifest.xml"));
      zos.write(new byte[] {1, 2, 3, 4});
      zos.closeEntry();
    }
    assertEquals(
        "DISGUISED_APK", FileSecurity.verifyMagicBytes(disguisedApk, "trailer.mp4").ruleId());

    File benign = tmp.newFile("notes.txt");
    Store.put(benign, "Hello Rill\n".getBytes(StandardCharsets.UTF_8));
    assertEquals(FileSecurity.Risk.SAFE, FileSecurity.verifyMagicBytes(benign, "notes.txt").risk());
  }

  @Test
  public void storeReadyRejectsDisguisedPayloadUnlessOverridden() throws IOException {
    Store store = new Store(tmp.getRoot());
    Transfer t = new Transfer();
    t.title = "Media";
    t.count = 1;
    Transfer.Part p = new Transfer.Part(0, "movie.mp4", 6);
    t.parts = Arrays.asList(p);
    BitSet mask = new BitSet();
    mask.set(0);
    t.select(mask);
    t.complete = true;

    File file = new File(store.data(t), p.path);
    Files.createDirectories(file.getParentFile().toPath());
    Store.put(file, new byte[] {0x4D, 0x5A, 0x01, 0x02, 0x03, 0x04});

    assertThrows(IOException.class, () -> store.ready(t, p));
    t.allowRiskyFiles = true;
    assertEquals(file, store.ready(t, p));
  }

  @Test
  public void validatesTorrentHeaderAndMime() throws IOException {
    FileSecurity.validateTorrentBytes("d8:announce".getBytes(StandardCharsets.US_ASCII));
    assertThrows(IOException.class, () -> FileSecurity.validateTorrentBytes(new byte[] {1, 2, 3}));
    assertTrue(
        FileSecurity.isBlockedMimeForOpen("application/vnd.android.package-archive", "app.apk"));
    assertFalse(FileSecurity.isBlockedMimeForOpen("video/mp4", "movie.mp4"));
  }
}
