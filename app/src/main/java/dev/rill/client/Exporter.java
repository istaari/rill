package dev.rill.client;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class Exporter {
  private static final int BUFFER_SIZE = 128 * 1024;

  interface Progress {
    void report(int percent) throws InterruptedIOException;
  }

  private Exporter() {}

  static String mime(String name) {
    int dot = name.lastIndexOf('.');
    String type =
        dot < 0
            ? null
            : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    return type == null ? "application/octet-stream" : type;
  }

  private static Uri create(ContentResolver cr, Uri parent, String mime, String name)
      throws IOException {
    String safeName = Transfer.clean(name);
    if (safeName.isEmpty()) {
      throw new IOException("Invalid exported filename.");
    }
    Uri uri = DocumentsContract.createDocument(cr, parent, mime, safeName);
    if (uri == null) {
      throw new IOException("The selected folder is not writable.");
    }
    return uri;
  }

  /** Only open newly created provider documents. Never replace a pre-existing file. */
  static void copy(Context context, Store store, Transfer t, Uri tree, Progress progress)
      throws IOException {
    ContentResolver cr = context.getContentResolver();
    Uri root =
        DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree));
    Map<String, Uri> dirs = new HashMap<>();
    long copied = 0;
    byte[] buffer = new byte[BUFFER_SIZE];
    for (Transfer.Part p : t.parts) {
      if (!t.selected.get(p.index)) {
        continue;
      }
      progress.report((int) (100d * copied / Math.max(1, t.total)));
      File source = store.ready(t, p);
      StringBuilder key = new StringBuilder();
      String[] segments = p.path.split("/");
      Uri dir = root;
      for (int i = 0; i < segments.length - 1; i++) {
        String path = key.append(segments[i]).append('/').toString();
        if (!dirs.containsKey(path)) {
          dirs.put(path, create(cr, dir, DocumentsContract.Document.MIME_TYPE_DIR, segments[i]));
        }
        dir = dirs.get(path);
      }
      Uri doc = create(cr, dir, mime(p.name()), p.name());
      try (InputStream in = new FileInputStream(source);
          OutputStream out = cr.openOutputStream(doc, "w")) {
        if (out == null) {
          throw new IOException("Cannot open destination.");
        }
        for (int n; (n = in.read(buffer)) != -1; ) {
          out.write(buffer, 0, n);
          copied += n;
          progress.report((int) (100d * copied / Math.max(1, t.total)));
        }
      } catch (IOException | RuntimeException e) {
        try {
          DocumentsContract.deleteDocument(cr, doc);
        } catch (Exception ignored) {
          // Best-effort cleanup of incomplete exported file.
        }
        throw e;
      }
    }
  }
}
