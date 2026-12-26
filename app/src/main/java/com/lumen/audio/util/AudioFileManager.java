package com.lumen.audio.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public class AudioFileManager {

    private static final String TAG = "AudioFileManager";
    private static final java.util.Map<String, Integer> INPUT_LEASES = new java.util.HashMap<>();

    /** Call from IO. File URIs use the original file; content URIs use a stable, owned staging path. */
    public static synchronized String getRealPathFromURI(Context context, Uri uri) {
        if (uri == null) return null;
        if ("file".equals(uri.getScheme()) || uri.getScheme() == null) {
            File source = new File(uri.getPath() == null ? uri.toString() : uri.getPath());
            return source.isFile() ? source.getAbsolutePath() : null;
        }
        File target = null;
        File temporary = null;
        try {
            File directory = new File(context.getCacheDir(), "8d_input");
            if (!directory.isDirectory() && !directory.mkdirs()) return null;
            String fileName = getFileName(context, uri);
            int dot = fileName.lastIndexOf('.');
            String extension = dot < 0 ? ".audio" : fileName.substring(dot).replaceAll("[^a-zA-Z0-9.]", "");
            target = new File(directory, stableDigest(getSourceIdentity(context, uri)) + extension);
            if (target.isFile() && target.length() > 0) return retainInput(target);
            temporary = new File(directory, target.getName() + ".tmp");
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) return null;
                try (FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[32 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                    output.getFD().sync();
                }
            }
            if (temporary.length() == 0 || !temporary.renameTo(target)) throw new IOException("Cannot stage audio");
            return retainInput(target);
        } catch (IOException | RuntimeException error) {
            Log.e(TAG, "Cannot stage audio", error);
            return null;
        } finally {
            if (temporary != null) temporary.delete();
        }
    }

    private static String retainInput(File input) throws IOException {
        String path = input.getCanonicalPath();
        INPUT_LEASES.put(path, INPUT_LEASES.getOrDefault(path, 0) + 1);
        return path;
    }

    public static String getSourceIdentity(Context context, Uri uri) {
        if ("file".equals(uri.getScheme()) || uri.getScheme() == null) {
            File file = new File(uri.getPath() == null ? uri.toString() : uri.getPath());
            return uri + ":" + file.length() + ":" + file.lastModified();
        }
        String identity = uri.toString();
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) identity += ":" + cursor.getLong(0);
        } catch (RuntimeException ignored) {}
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DATE_MODIFIED}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) identity += ":" + cursor.getLong(0);
        } catch (RuntimeException ignored) {}
        return identity;
    }

    public static String stableDigest(String identity) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder encoded = new StringBuilder(hash.length * 2);
            for (byte value : hash) encoded.append(String.format(Locale.ROOT, "%02x", value & 255));
            return encoded.toString();
        } catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }

    /** Never delete a caller's source file. Only inputs staged in our own cache directory are owned. */
    public static synchronized void releaseStagedInput(Context context, String path) {
        if (path == null) return;
        try {
            File file = new File(path).getCanonicalFile();
            File directory = new File(context.getCacheDir(), "8d_input").getCanonicalFile();
            if (directory.equals(file.getParentFile())) {
                int leases = INPUT_LEASES.getOrDefault(file.getAbsolutePath(), 0);
                if (leases > 1) INPUT_LEASES.put(file.getAbsolutePath(), leases - 1);
                else { INPUT_LEASES.remove(file.getAbsolutePath()); file.delete(); }
            }
        } catch (IOException ignored) {}
    }

    public static File createOutputFile(Context context, String fileName) {
        return createOutputFile(context, fileName, "Lumen");
    }

    public static File createOutputFile(Context context, String fileName, String folder) {
        if (!fileName.toLowerCase(Locale.ROOT).matches(".*\\.(m4a|mp3|mp4|webm|ogg|opus|aac|flac)$")) {
            fileName = fileName + ".m4a";
        }

        String cleanName = DownloadFileNames.storageName(fileName);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ - Create temp file in cache for FFmpeg processing
            File tempDir = new File(context.getCacheDir(), "Lumen_output");
            if (!tempDir.exists()) tempDir.mkdirs();

            File tempFile = new File(tempDir, cleanName);
            Log.d(TAG, "Temp output file for processing: " + tempFile.getAbsolutePath());
            return tempFile;
        } else {
            // Android 9 and below - Direct file access to Downloads/Lumen
            File downloadsDir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), folder);
            if (!downloadsDir.exists()) downloadsDir.mkdirs();

            File outputFile = new File(downloadsDir, cleanName);
            Log.d(TAG, "Output file (legacy): " + outputFile.getAbsolutePath());
            return outputFile;
        }
    }

    public static void scanFile(Context context, File file) {
        try {
            publishFile(context, file);
        } catch (IOException e) {
            Log.e(TAG, "scanFile failed", e);
        }
    }

    public static Uri publishFile(Context context, File file) throws IOException {
        return publishFile(context, file, "Lumen");
    }

    public static Uri publishFile(Context context, File file, String folder) throws IOException {
        return publishFile(context, file, folder, null);
    }

    public static Uri publishFile(Context context, File file, String folder, LocalTrackMetadata metadata) throws IOException {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".webm")) {
            throw new IOException("WebM audio must be remuxed to Ogg before publishing");
        }
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            throw new IOException("MP4 video must be remuxed to audio-only M4A before publishing");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return copyToMediaStore(context, file, folder, metadata);
        } else {
            if (!file.isFile() || file.length() == 0) throw new IOException("Audio file is empty");
            Uri uri = Uri.fromFile(file);
            context.sendBroadcast(new android.content.Intent(
                    android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, uri));
            return uri;
        }
    }

    private static Uri copyToMediaStore(Context context, File sourceFile, String folder, LocalTrackMetadata supplied) throws IOException {
        if (!sourceFile.isFile() || sourceFile.length() == 0) {
            throw new IOException("Audio file is empty: " + sourceFile.getName());
        }

        LocalTrackMetadata metadata = LocalSongResolver.publicationMetadata(context, sourceFile, supplied);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, sourceFile.getName());
        if (metadata.getTitle() != null) values.put(MediaStore.Audio.Media.TITLE, metadata.getTitle());
        if (metadata.getArtist() != null) values.put(MediaStore.Audio.Media.ARTIST, metadata.getArtist());
        if (metadata.getAlbum() != null) values.put(MediaStore.Audio.Media.ALBUM, metadata.getAlbum());
        values.put(MediaStore.Audio.Media.IS_MUSIC, 1);
        
        String extension = sourceFile.getName().substring(sourceFile.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mimeType;
        switch (extension) {
            case "mp3": mimeType = "audio/mpeg"; break;
            case "ogg": mimeType = "audio/ogg"; break;
            case "opus": mimeType = "audio/opus"; break;
            case "aac": mimeType = "audio/aac"; break;
            case "flac": mimeType = "audio/flac"; break;
            default: mimeType = "audio/mp4";
        }
        values.put(MediaStore.Audio.Media.MIME_TYPE, mimeType);

        // Save under Music/Lumen folder
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + folder);
            values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        }

        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        Uri itemUri = resolver.insert(collection, values);

        if (itemUri == null) {
            throw new IOException("Failed to create MediaStore entry");
        }

        try (InputStream in = new java.io.FileInputStream(sourceFile);
             OutputStream out = resolver.openOutputStream(itemUri)) {

            if (out == null) {
                throw new IOException("Failed to open MediaStore output stream");
            }

            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }

            out.flush();
        } catch (IOException | RuntimeException e) {
            resolver.delete(itemUri, null, null);
            throw e;
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear();
                values.put(MediaStore.Audio.Media.IS_PENDING, 0);
                if (resolver.update(itemUri, values, null, null) == 0) {
                    throw new IOException("Failed to publish downloaded audio");
                }
            }

            Log.d(TAG, "File copied to MediaStore successfully: Music/Lumen/" + sourceFile.getName());
            return itemUri;
        } catch (IOException | RuntimeException e) {
            resolver.delete(itemUri, null, null);
            throw e;
        }
    }

    private static String getFileName(Context context, Uri uri) {
        String name = null;

        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME);
                    name = cursor.getString(nameIndex);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error getting filename: " + e.getMessage());
            }
        }

        if (name == null) {
            name = uri.getLastPathSegment();
        }

        return name != null ? name : "audio.m4a";
    }
}
