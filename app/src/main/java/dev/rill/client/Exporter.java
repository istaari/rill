package dev.rill.client;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.*;

final class Exporter {
  interface Progress {
    void report(int percent) throws InterruptedIOException;
  }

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
    Uri uri = DocumentsContract.createDocument(cr, parent, mime, name);
    if (uri == null) throw new IOException("The selected folder is not writable.");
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
    byte[] buffer = new byte[128 * 1024];
    for (Transfer.Part p : t.parts)
      if (t.selected.get(p.index)) {
        progress.report((int) (100d * copied / Math.max(1, t.total)));
        File source = store.ready(t, p);
        StringBuilder key = new StringBuilder();
        String[] segments = p.path.split("/");
        Uri dir = root;
        for (int i = 0; i < segments.length - 1; i++) {
          String path = key.append(segments[i]).append('/').toString();
          if (!dirs.containsKey(path))
            dirs.put(path, create(cr, dir, DocumentsContract.Document.MIME_TYPE_DIR, segments[i]));
          dir = dirs.get(path);
        }
        Uri doc = create(cr, dir, mime(p.name()), p.name());
        try (InputStream in = new FileInputStream(source);
            OutputStream out = cr.openOutputStream(doc, "w")) {
          if (out == null) throw new IOException("Cannot open destination.");
          for (int n; (n = in.read(buffer)) != -1; ) {
            out.write(buffer, 0, n);
            copied += n;
            progress.report((int) (100d * copied / Math.max(1, t.total)));
          }
        } catch (IOException | RuntimeException e) {
          try {
            DocumentsContract.deleteDocument(cr, doc);
          } catch (Exception ignored) {
          }
          throw e;
        }
      }
  }
}
