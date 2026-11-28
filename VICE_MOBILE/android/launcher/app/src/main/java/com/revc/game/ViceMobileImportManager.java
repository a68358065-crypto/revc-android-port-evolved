package com.revc.game;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.database.Cursor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * VICE MOBILE PC-data import helper.
 * Uses Android SAF and copies user-owned assets to app-private storage.
 * It never executes or imports Windows executable code.
 *
 * Integration is intentionally separate from SDLActivity: import first,
 * then launch the game with --dir pointing to the returned private path.
 */
public final class ViceMobileImportManager {
    private ViceMobileImportManager() {}

    public static final int REQUEST_PICK_GAME_TREE = 7412;
    public static final String PREFS = "vice_mobile_import";
    public static final String KEY_TREE_URI = "pc_game_tree_uri";
    public static final String IMPORT_DIR = "vice_city_data";

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onProgress(String currentName, int percent);
        void onComplete(Result result);
    }

    public static final class Result {
        public final boolean success;
        public final String path;
        public final String message;
        public Result(boolean ok, String p, String m) {
            success = ok; path = p; message = m;
        }
    }

    public static final class ImportTask {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        public void cancel() { cancelled.set(true); }
    }

    public static Intent pickerIntent() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        return i;
    }

    /** Call from Activity.onActivityResult() for REQUEST_PICK_GAME_TREE. */
    public static Uri acceptPickerResult(Context context, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return null;
        Uri tree = data.getData();
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            context.getContentResolver().takePersistableUriPermission(tree, flags);
        } catch (SecurityException ignored) {
            // Some SAF providers return non-persistable permissions; current-session use may still work.
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TREE_URI, tree.toString()).apply();
        return tree;
    }

    public static Uri savedTree(Context context) {
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_TREE_URI, null);
        if (value == null) return null;
        try { return Uri.parse(value); } catch (Exception e) { return null; }
    }

    public static void clearSavedTree(Context context) {
        Uri old = savedTree(context);
        if (old != null) {
            try { context.getContentResolver().releasePersistableUriPermission(old,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
            catch (Exception ignored) {}
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_TREE_URI).apply();
    }

    public static ImportTask importAsync(Context context, Uri tree, Callback callback) {
        final Context app = context.getApplicationContext();
        final ImportTask task = new ImportTask();
        WORKER.execute(() -> {
            Result result = doImport(app, tree, task, callback);
            MAIN.post(() -> callback.onComplete(result));
        });
        return task;
    }

    private static Result doImport(Context context, Uri tree, ImportTask task, Callback callback) {
        File base = context.getFilesDir();
        File stage = new File(base, IMPORT_DIR + ".staging");
        File destination = new File(base, IMPORT_DIR);
        File backup = new File(base, IMPORT_DIR + ".backup");
        try {
            deleteRecursively(stage);
            if (!stage.mkdirs() && !stage.isDirectory())
                return new Result(false, null, "Could not create staging directory.");

            Uri rootDoc = DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            copyChildren(context.getContentResolver(), tree, rootDoc, stage, task, callback);

            if (task.cancelled.get()) {
                deleteRecursively(stage);
                return new Result(false, null, "Import cancelled.");
            }

            List<String> missing = validateFolders(stage);
            if (!missing.isEmpty()) {
                deleteRecursively(stage);
                return new Result(false, null, "Required folders missing: " + join(missing));
            }

            // Keep previous data recoverable until the new staged tree is moved successfully.
            deleteRecursively(backup);
            if (destination.exists() && !destination.renameTo(backup)) {
                deleteRecursively(stage);
                return new Result(false, null, "Could not safely move the previous data aside.");
            }
            if (!stage.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination);
                deleteRecursively(stage);
                return new Result(false, null, "Finalizing import failed; previous data restored if possible.");
            }
            deleteRecursively(backup);
            return new Result(true, destination.getAbsolutePath(), "Import finished and basic folder validation passed.");
        } catch (Exception e) {
            deleteRecursively(stage);
            if (!destination.exists() && backup.exists()) backup.renameTo(destination);
            return new Result(false, null, "Import error: " + e.getMessage());
        }
    }

    private static void copyChildren(ContentResolver resolver, Uri tree, Uri parentDoc,
                                    File outputDir, ImportTask task, Callback callback) throws Exception {
        String parentId = DocumentsContract.getDocumentId(parentDoc);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        String[] columns = { DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE };
        try (Cursor c = resolver.query(children, columns, null, null, null)) {
            if (c == null) throw new IOException("SAF provider returned no folder listing.");
            while (c.moveToNext()) {
                if (task.cancelled.get()) return;
                String id = c.getString(0);
                String name = safeName(c.getString(1));
                String mime = c.getString(2);
                if (isWindowsCode(name)) continue;
                Uri child = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                File out = new File(outputDir, name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (!out.mkdirs() && !out.isDirectory()) throw new IOException("Cannot create folder " + name);
                    copyChildren(resolver, tree, child, out, task, callback);
                } else {
                    copyOne(resolver, child, out, task, name);
                    if (callback != null) MAIN.post(() -> callback.onProgress(name, -1));
                }
            }
        }
    }

    private static void copyOne(ContentResolver resolver, Uri source, File target,
                               ImportTask task, String name) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs())
            throw new IOException("Cannot create destination directory.");
        try (InputStream in = resolver.openInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            if (in == null) throw new IOException("Cannot read source file: " + name);
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (task.cancelled.get()) throw new IOException("Import cancelled.");
                out.write(buffer, 0, count);
            }
            out.flush();
        }
    }

    private static boolean isWindowsCode(String file) {
        String n = file.toLowerCase(Locale.ROOT);
        return n.endsWith(".exe") || n.endsWith(".dll") || n.endsWith(".asi");
    }

    private static String safeName(String name) throws IOException {
        if (name == null || name.trim().isEmpty() || ".".equals(name) || "..".equals(name)
                || name.contains("/") || name.contains("\\"))
            throw new IOException("Unsafe filename from provider.");
        return name;
    }

    private static List<String> validateFolders(File root) {
        String[] required = {"models", "data", "audio", "text"};
        List<String> missing = new ArrayList<>();
        for (String expected : required) {
            boolean found = false;
            File[] children = root.listFiles();
            if (children != null) for (File f : children) {
                if (f.isDirectory() && f.getName().equalsIgnoreCase(expected)) found = true;
            }
            if (!found) missing.add(expected + "/");
        }
        return missing;
    }

    private static String join(List<String> items) {
        StringBuilder b = new StringBuilder();
        for (int i=0; i<items.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(items.get(i));
        }
        return b.toString();
    }

    private static boolean deleteRecursively(File f) {
        if (!f.exists()) return true;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File child : children) {
                if (!deleteRecursively(child)) return false;
            }
        }
        return f.delete();
    }
}
