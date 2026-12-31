package dev.rill.client;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Pure-Java pre-download and post-download file security analyzer. */
final class FileSecurity {
  /** Classification level returned by {@link FileSecurity} checks. */
  enum Risk {
    SAFE,
    SUSPICIOUS,
    BLOCKED
  }

  /** Result of a path or content inspection, including a machine-readable rule ID and message. */
  record Assessment(Risk risk, String ruleId, String reason) {
    /** Returns a shared {@link Risk#SAFE} assessment. */
    static Assessment safe() {
      return new Assessment(Risk.SAFE, "SAFE", "");
    }

    /** Returns {@code true} if the file should be blocked from auto-selection or opening. */
    boolean isBlocked() {
      return risk == Risk.BLOCKED;
    }

    /**
     * Returns {@code true} if the file is either {@link Risk#SUSPICIOUS} or {@link Risk#BLOCKED}.
     */
    boolean isRisky() {
      return risk != Risk.SAFE;
    }
  }

  private static final int HEADER_PROBE_BYTES = 512;
  private static final int MIN_MAGIC_BYTES = 4;
  private static final int MAX_ZIP_ENTRIES_INSPECT = 256;

  private static final Set<String> BLOCKED_EXTENSIONS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "apk",
                  "apks",
                  "apkm",
                  "xapk",
                  "aab",
                  "dex",
                  "odex",
                  "so",
                  "exe",
                  "msi",
                  "msp",
                  "scr",
                  "com",
                  "bat",
                  "cmd",
                  "ps1",
                  "vbs",
                  "vbe",
                  "js",
                  "jse",
                  "wsf",
                  "wsh",
                  "hta",
                  "lnk",
                  "pif",
                  "cpl",
                  "dll",
                  "sys",
                  "reg",
                  "inf",
                  "jar",
                  "sh",
                  "elf",
                  "dmg",
                  "pkg",
                  "appimage")));

  private static final Set<String> SUSPICIOUS_EXTENSIONS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "docm", "xlsm", "pptm", "iso", "img", "vhd", "vhdx", "chm", "svg", "html", "htm",
                  "url")));

  private static final Set<String> BENIGN_DECOY_EXTENSIONS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "mp4", "mkv", "avi", "mov", "mp3", "flac", "jpg", "jpeg", "png", "gif", "webp",
                  "pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "zip", "rar", "7z",
                  "epub")));

  private static final Set<String> ZIP_CONTAINER_EXTENSIONS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "zip", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "cbz", "jar", "apk",
                  "aab", "xapk", "apks", "apkm")));

  private static final Set<String> TEXT_OR_SCRIPT_EXTENSIONS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "sh", "bash", "zsh", "py", "rb", "pl", "txt", "md", "csv", "json", "xml", "yaml",
                  "yml")));

  private static final Set<String> BLOCKED_MIME_TYPES =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "application/vnd.android.package-archive",
                  "application/x-msdownload",
                  "application/x-msdos-program",
                  "application/x-sh",
                  "application/x-shellscript",
                  "application/x-executable",
                  "application/x-dosexec")));

  private FileSecurity() {}

  /**
   * Evaluates a torrent entry path for bidi spoofing, double extensions, and dangerous extensions.
   */
  static Assessment assessPath(String path) {
    if (path == null || path.isEmpty()) {
      return new Assessment(Risk.BLOCKED, "EMPTY_PATH", "Empty file path.");
    }
    if (hasBidiOrInvisibleChars(path)) {
      return new Assessment(
          Risk.BLOCKED,
          "BIDI_SPOOF",
          "Blocked: filename contains hidden directional or zero-width characters.");
    }
    int slash = path.lastIndexOf('/');
    String name = slash >= 0 ? path.substring(slash + 1) : path;
    String lower = name.toLowerCase(Locale.ROOT);
    int lastDot = lower.lastIndexOf('.');
    if (lastDot < 0 || lastDot == lower.length() - 1) {
      return Assessment.safe();
    }
    String ext = lower.substring(lastDot + 1);
    if (BLOCKED_EXTENSIONS.contains(ext)) {
      String stem = lower.substring(0, lastDot);
      int prevDot = stem.lastIndexOf('.');
      if (prevDot >= 0 && prevDot < stem.length() - 1) {
        String prevExt = stem.substring(prevDot + 1);
        if (BENIGN_DECOY_EXTENSIONS.contains(prevExt)) {
          return new Assessment(
              Risk.BLOCKED,
              "DOUBLE_EXTENSION",
              "Blocked: disguised double extension (." + prevExt + "." + ext + ").");
        }
      }
      return new Assessment(
          Risk.BLOCKED,
          "DANGEROUS_EXTENSION",
          "Blocked: executable or installer file (." + ext + ").");
    }
    if (SUSPICIOUS_EXTENSIONS.contains(ext)) {
      return new Assessment(
          Risk.SUSPICIOUS,
          "SUSPICIOUS_EXTENSION",
          "Caution: scriptable, macro, or disk image file (." + ext + ").");
    }
    return Assessment.safe();
  }

  /**
   * Inspects file header bytes and ZIP entries to detect disguised executables, scripts, or APKs.
   */
  static Assessment verifyMagicBytes(File file, String path) throws IOException {
    if (file == null || !file.isFile() || file.length() < MIN_MAGIC_BYTES) {
      return Assessment.safe();
    }
    byte[] header = new byte[HEADER_PROBE_BYTES];
    int read;
    try (InputStream in = new FileInputStream(file)) {
      read = in.read(header);
    }
    if (read < MIN_MAGIC_BYTES) {
      return Assessment.safe();
    }
    String ext = extensionOf(path);
    if (isPeHeader(header, read)
        && !"exe".equals(ext)
        && !"dll".equals(ext)
        && !"sys".equals(ext)) {
      return new Assessment(
          Risk.BLOCKED,
          "MAGIC_PE",
          "Blocked: file contains a Windows executable header disguised as ." + ext + ".");
    }
    if (isElfHeader(header, read) && !"so".equals(ext) && !"elf".equals(ext)) {
      return new Assessment(
          Risk.BLOCKED,
          "MAGIC_ELF",
          "Blocked: file contains a native ELF binary disguised as ." + ext + ".");
    }
    if (isMachOHeader(header, read)) {
      return new Assessment(
          Risk.BLOCKED, "MAGIC_MACHO", "Blocked: file contains a Mach-O executable binary.");
    }
    if (isDexHeader(header, read) && !"dex".equals(ext)) {
      return new Assessment(
          Risk.BLOCKED,
          "MAGIC_DEX",
          "Blocked: file contains Android Dalvik bytecode disguised as ." + ext + ".");
    }
    if (isLnkHeader(header, read)) {
      return new Assessment(
          Risk.BLOCKED, "MAGIC_LNK", "Blocked: file contains a Windows shortcut (.lnk) payload.");
    }
    if (header[0] == '#' && header[1] == '!' && !TEXT_OR_SCRIPT_EXTENSIONS.contains(ext)) {
      return new Assessment(
          Risk.BLOCKED,
          "MAGIC_SCRIPT",
          "Blocked: file starts with a shell script header disguised as ." + ext + ".");
    }
    if (isZipHeader(header, read) && !ZIP_CONTAINER_EXTENSIONS.contains(ext)) {
      if (containsApkMarkers(file)) {
        return new Assessment(
            Risk.BLOCKED,
            "DISGUISED_APK",
            "Blocked: file is a disguised Android package (APK) renamed to ." + ext + ".");
      }
    }
    return Assessment.safe();
  }

  /** Verifies that {@code bytes} begins with a bencoded dictionary marker ({@code 'd'}). */
  static void validateTorrentBytes(byte[] bytes) throws IOException {
    if (bytes == null || bytes.length == 0 || bytes[0] != 'd') {
      throw new IOException("Invalid .torrent file format.");
    }
  }

  /**
   * Returns {@code true} if {@code mime} or {@code filename} indicates a blocked executable type.
   */
  static boolean isBlockedMimeForOpen(String mime, String filename) {
    if (mime != null && BLOCKED_MIME_TYPES.contains(mime.toLowerCase(Locale.ROOT))) {
      return true;
    }
    return assessPath(filename).isBlocked();
  }

  private static boolean hasBidiOrInvisibleChars(String text) {
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if ((c >= '\u202A' && c <= '\u202E')
          || (c >= '\u2066' && c <= '\u2069')
          || (c >= '\u200B' && c <= '\u200D')
          || c == '\uFEFF') {
        return true;
      }
    }
    return false;
  }

  private static String extensionOf(String path) {
    if (path == null) {
      return "";
    }
    int slash = path.lastIndexOf('/');
    String name = slash >= 0 ? path.substring(slash + 1) : path;
    int dot = name.lastIndexOf('.');
    if (dot < 0 || dot == name.length() - 1) {
      return "";
    }
    return name.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  private static boolean isPeHeader(byte[] b, int len) {
    return len >= 2 && b[0] == 0x4D && b[1] == 0x5A;
  }

  private static boolean isElfHeader(byte[] b, int len) {
    return len >= 4 && b[0] == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F';
  }

  private static boolean isMachOHeader(byte[] b, int len) {
    if (len < 4) {
      return false;
    }
    int magic =
        ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
    return magic == 0xFEEDFACE || magic == 0xCEFAEDFE || magic == 0xFEEDFACF || magic == 0xCFFAEDFE;
  }

  private static boolean isDexHeader(byte[] b, int len) {
    return len >= 4 && b[0] == 'd' && b[1] == 'e' && b[2] == 'x' && b[3] == '\n';
  }

  private static boolean isLnkHeader(byte[] b, int len) {
    return len >= 8
        && b[0] == 0x4C
        && b[1] == 0x00
        && b[2] == 0x00
        && b[3] == 0x00
        && b[4] == 0x01
        && b[5] == 0x14
        && b[6] == 0x02
        && b[7] == 0x00;
  }

  private static boolean isZipHeader(byte[] b, int len) {
    return len >= 4 && b[0] == 0x50 && b[1] == 0x4B && b[2] == 0x03 && b[3] == 0x04;
  }

  private static boolean containsApkMarkers(File file) {
    try (ZipFile zip = new ZipFile(file)) {
      Enumeration<? extends ZipEntry> entries = zip.entries();
      int count = 0;
      while (entries.hasMoreElements() && count++ < MAX_ZIP_ENTRIES_INSPECT) {
        String entryName = entries.nextElement().getName();
        if ("AndroidManifest.xml".equals(entryName) || "classes.dex".equals(entryName)) {
          return true;
        }
      }
    } catch (IOException ignored) {
      return false;
    }
    return false;
  }
}
