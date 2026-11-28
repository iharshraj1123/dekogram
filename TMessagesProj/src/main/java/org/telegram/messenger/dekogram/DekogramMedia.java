package org.telegram.messenger.dekogram;

import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileStreamLoadOperation;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

public class DekogramMedia {

    private static final ConcurrentHashMap<String, Long> inFlightExports = new ConcurrentHashMap<>();
    private static final long EXPORT_LOCK_TTL_MS = 120_000L;

    public static String extractFileId(File sourceFile) {
        if (sourceFile == null) {
            return null;
        }
        String name = sourceFile.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        if (base.contains("_")) {
            int idx = base.indexOf('_');
            String afterUnderscore = base.substring(idx + 1);
            if (afterUnderscore.matches("\\d+")) {
                return afterUnderscore;
            }
        }
        if (base.matches("\\d+")) {
            return base;
        }
        return base;
    }

    public static String resolveSaveFileName(File targetDir, String name, String extension, int type, long postDateSeconds) {
        return resolveSaveFileName(targetDir, null, name, extension, type, postDateSeconds);
    }

    public static String resolveSaveFileName(File targetDir, File sourceFile, String name, String extension, int type, long postDateSeconds) {
        if (!DekogramConfig.PRESERVE_ORIGINAL_FILENAMES) {
            return null;
        }

        String cleanExt = !TextUtils.isEmpty(extension) ? extension : (type == 1 ? "mp4" : (type == 0 ? "jpg" : "bin"));

        // Video Naming Modes (type == 1: Video)
        if (type == 1) {
            int mode = DekogramConfig.getVideoNamingMode();
            String fileId = extractFileId(sourceFile);

            if (mode == DekogramConfig.VIDEO_NAMING_FILE_ID && !TextUtils.isEmpty(fileId)) {
                String candidate = fileId + "." + cleanExt;
                return checkCollision(targetDir, candidate);
            } else if (mode == DekogramConfig.VIDEO_NAMING_FILE_ID_AND_NAME && !TextUtils.isEmpty(fileId)) {
                if (!TextUtils.isEmpty(name) && !name.trim().isEmpty()) {
                    String baseName = name.trim();
                    if (baseName.toLowerCase().endsWith("." + cleanExt.toLowerCase())) {
                        baseName = baseName.substring(0, baseName.length() - (cleanExt.length() + 1));
                    }
                    String candidate = fileId + "_" + baseName + "." + cleanExt;
                    return checkCollision(targetDir, candidate);
                } else {
                    String candidate = fileId + "." + cleanExt;
                    return checkCollision(targetDir, candidate);
                }
            }
        }

        // Default Mode: Original file name
        if (TextUtils.isEmpty(name) || name.trim().isEmpty()) {
            Date date = postDateSeconds > 0 ? new Date(postDateSeconds * 1000L) : new Date();
            String dateStr = new SimpleDateFormat("yyyyMMdd", Locale.US).format(date);
            int random5 = 10000 + Utilities.random.nextInt(90000);
            return dateStr + "_" + random5 + "." + cleanExt;
        }

        String finalName = name.trim();
        if (!TextUtils.isEmpty(cleanExt) && !finalName.toLowerCase().endsWith("." + cleanExt.toLowerCase())) {
            finalName = finalName + "." + cleanExt;
        }

        return checkCollision(targetDir, finalName);
    }

    private static String checkCollision(File targetDir, String finalName) {
        if (targetDir != null && targetDir.exists()) {
            File testFile = new File(targetDir, finalName);
            if (testFile.exists()) {
                int dot = finalName.lastIndexOf('.');
                String base = dot > 0 ? finalName.substring(0, dot) : finalName;
                String ext = dot > 0 ? finalName.substring(dot) : "";
                for (int i = 0; i < 10; i++) {
                    int random5 = 10000 + Utilities.random.nextInt(90000);
                    String candidateName = base + "_" + random5 + ext;
                    if (!new File(targetDir, candidateName).exists()) {
                        return candidateName;
                    }
                }
            }
        }
        return finalName;
    }

    public static String getRelativeStoragePath(int type) {
        if (type == 0) {
            return Environment.DIRECTORY_PICTURES + File.separator + DekogramConfig.DIR_NAME + File.separator;
        } else if (type == 1) {
            return Environment.DIRECTORY_DOWNLOADS + File.separator + DekogramConfig.DIR_NAME + File.separator + "Videos" + File.separator;
        } else if (type == 2) {
            return Environment.DIRECTORY_DOWNLOADS + File.separator + DekogramConfig.DIR_NAME + File.separator;
        } else {
            return Environment.DIRECTORY_MUSIC + File.separator + DekogramConfig.DIR_NAME + File.separator;
        }
    }

    public static File getPublicStorageDirectory(int type) {
        if (type == 0) {
            return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), DekogramConfig.DIR_NAME);
        } else if (type == 1) {
            return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DekogramConfig.DIR_NAME + File.separator + "Videos");
        } else if (type == 2) {
            return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DekogramConfig.DIR_NAME);
        } else {
            return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), DekogramConfig.DIR_NAME);
        }
    }

    public static boolean shouldDeleteInternalCache() {
        return DekogramConfig.SINGLE_FILE_STORAGE;
    }

    public static boolean isInPublicDekogramStorage(File file) {
        if (file == null) {
            return false;
        }
        try {
            String filePath = file.getCanonicalPath();
            for (int type = 0; type <= 3; type++) {
                File dir = getPublicStorageDirectory(type);
                if (dir != null) {
                    String dirPath = dir.getCanonicalPath();
                    if (filePath.equals(dirPath) || filePath.startsWith(dirPath + File.separator)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static boolean isAlreadyInPublicStorage(File file, int type) {
        if (file == null) {
            return false;
        }
        try {
            String filePath = file.getCanonicalPath();
            File dir = getPublicStorageDirectory(type);
            if (dir != null) {
                String dirPath = dir.getCanonicalPath();
                if (filePath.equals(dirPath) || filePath.startsWith(dirPath + File.separator)) {
                    return true;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static boolean shouldTrackDownload(TLRPC.Document document, Object parentObject, int cacheType, Object stream, FileLoader fileLoader) {
        if (document == null || !(parentObject instanceof MessageObject)) {
            return false;
        }
        MessageObject msgObj = (MessageObject) parentObject;
        if (msgObj.isAnyKindOfSticker() || msgObj.isRoundVideo() || msgObj.isVoice()) {
            return false;
        }
        if (cacheType == 10 || cacheType == FileLoader.PRELOAD_CACHE_TYPE) {
            return false;
        }
        if (stream != null && !msgObj.putInDownloadsStore) {
            return false;
        }
        TLRPC.Document primaryDoc = msgObj.getDocument();
        if (primaryDoc != null && primaryDoc.id != document.id && (msgObj.qualityToSave == null || msgObj.qualityToSave.id != document.id)) {
            return false;
        }
        if (!(msgObj.putInDownloadsStore || msgObj.isVideo() || msgObj.isDocument())) {
            return false;
        }
        if (fileLoader != null) {
            File existing = fileLoader.getPathToAttach(document, false);
            if (existing != null && existing.exists() && (document.size <= 0 || existing.length() == document.size)) {
                return false;
            }
        }
        return true;
    }

    public static boolean shouldRemoveFromDownloadsOnFail(Object parentObject, int reason) {
        if (reason == 0) {
            return true;
        }
        if (reason == 1 && parentObject instanceof MessageObject) {
            return !((MessageObject) parentObject).putInDownloadsStore;
        }
        return false;
    }

    private static boolean isManifestDocument(TLRPC.Document document, MessageObject messageObject) {
        if (document == null || messageObject == null) {
            return false;
        }
        if ("application/x-mpegURL".equalsIgnoreCase(document.mime_type) || "application/dash+xml".equalsIgnoreCase(document.mime_type)) {
            return true;
        }
        TLRPC.Document primaryDoc = messageObject.getDocument();
        if (primaryDoc != null && primaryDoc.id != document.id && (messageObject.qualityToSave == null || messageObject.qualityToSave.id != document.id)) {
            String docName = FileLoader.getDocumentFileName(document);
            if (!TextUtils.isEmpty(docName)) {
                String lower = docName.toLowerCase(Locale.US);
                if (lower.endsWith(".m3u8") || lower.endsWith(".mpd")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean tryAcquireExportLock(String key) {
        long now = System.currentTimeMillis();
        Long prev = inFlightExports.get(key);
        if (prev != null && (now - prev) < EXPORT_LOCK_TTL_MS) {
            return false;
        }
        inFlightExports.put(key, now);
        return true;
    }

    private static String resolveSavedPathFromUri(Uri uri, int mediaType, String fallbackFileName) {
        if (uri == null) {
            return null;
        }
        String savedPath = AndroidUtilities.getPath(uri);
        if (TextUtils.isEmpty(savedPath) && "file".equalsIgnoreCase(uri.getScheme())) {
            savedPath = uri.getPath();
        }
        File dir = getPublicStorageDirectory(mediaType);
        if (TextUtils.isEmpty(savedPath) && "content".equalsIgnoreCase(uri.getScheme())) {
            try (Cursor cursor = ApplicationLoader.applicationContext.getContentResolver().query(
                    uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        String displayName = cursor.getString(idx);
                        if (!TextUtils.isEmpty(displayName) && dir != null) {
                            File candidate = new File(dir, displayName);
                            if (candidate.exists() && candidate.length() > 0) {
                                savedPath = candidate.getAbsolutePath();
                            }
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
        }
        if (TextUtils.isEmpty(savedPath) && dir != null && !TextUtils.isEmpty(fallbackFileName)) {
            File candidate = new File(dir, fallbackFileName);
            if (candidate.exists() && candidate.length() > 0) {
                savedPath = candidate.getAbsolutePath();
            }
        }
        return savedPath;
    }

    public static void cleanupInternalCacheIfExported(int currentAccount, TLRPC.Document document, File currentFile) {
        if (!shouldDeleteInternalCache() || document == null || currentFile == null || !currentFile.exists()) {
            return;
        }
        if (isInPublicDekogramStorage(currentFile) || FileStreamLoadOperation.allStreams.containsKey(document.id)) {
            return;
        }
        try {
            int dirType = MessageObject.isVideoDocument(document) ? FileLoader.MEDIA_DIR_VIDEO : FileLoader.MEDIA_DIR_DOCUMENT;
            String savedPath = FileLoader.getInstance(currentAccount).getFileDatabase().getPath(document.id, document.dc_id, dirType, false);
            if (!TextUtils.isEmpty(savedPath) && !currentFile.getAbsolutePath().equals(savedPath)) {
                File savedFile = new File(savedPath);
                if (savedFile.exists() && savedFile.canRead() && isInPublicDekogramStorage(savedFile) && savedFile.length() == currentFile.length()) {
                    currentFile.delete();
                }
            }
        } catch (Throwable ignore) {
        }
    }

    public static void handleDownloadCompleted(Object parentObject, TLRPC.Document document, File finalFile, FileLoader fileLoader, DownloadController downloadController) {
        handleDownloadCompleted(parentObject, document, finalFile, false, fileLoader, downloadController);
    }

    public static void handleDownloadCompleted(Object parentObject, TLRPC.Document document, File finalFile, boolean isPreload, FileLoader fileLoader, DownloadController downloadController) {
        if (isPreload || !(parentObject instanceof MessageObject)) {
            return;
        }
        MessageObject messageObject = (MessageObject) parentObject;
        if (document != null && (messageObject.putInDownloadsStore || messageObject.isVideo() || messageObject.isDocument())) {
            if (isManifestDocument(document, messageObject)) {
                return;
            }
            if (downloadController != null) {
                downloadController.onDownloadComplete(messageObject);
            }
            if (!DekogramConfig.AUTO_EXPORT_MEDIA || messageObject.isRoundVideo() || messageObject.isVoice() || messageObject.isAnyKindOfSticker()) {
                return;
            }
            if (finalFile == null || !finalFile.exists() || finalFile.length() <= 0) {
                return;
            }
            if (isInPublicDekogramStorage(finalFile)) {
                document.localPath = finalFile.getAbsolutePath();
                return;
            }
            final int dirType = MessageObject.isVideoDocument(document) ? FileLoader.MEDIA_DIR_VIDEO : FileLoader.MEDIA_DIR_DOCUMENT;
            final long origSize = finalFile.length();
            if (fileLoader != null) {
                String existingPath = fileLoader.getFileDatabase().getPath(document.id, document.dc_id, dirType, true);
                if (!TextUtils.isEmpty(existingPath)) {
                    File existingFile = new File(existingPath);
                    if (existingFile.exists() && existingFile.canRead() && isInPublicDekogramStorage(existingFile) && existingFile.length() == origSize) {
                        document.localPath = existingPath;
                        if (shouldDeleteInternalCache() && !finalFile.getAbsolutePath().equals(existingPath) && !FileStreamLoadOperation.allStreams.containsKey(document.id)) {
                            finalFile.delete();
                        }
                        return;
                    }
                }
            }
            final String exportKey = document.dc_id + "_" + document.id;
            if (!tryAcquireExportLock(exportKey)) {
                return;
            }
            String fileNameToSave = FileLoader.getDocumentFileName(document);
            int mediaType = messageObject.isVideo() ? 1 : (messageObject.isDocument() ? 2 : 0);
            long postDate = messageObject.messageOwner != null ? messageObject.messageOwner.date : 0;
            final File origFile = finalFile;
            MediaController.saveFile(finalFile.getAbsolutePath(), ApplicationLoader.applicationContext, mediaType, fileNameToSave, document.mime_type, uri -> {
                try {
                    if (uri != null) {
                        String savedPath = resolveSavedPathFromUri(uri, mediaType, fileNameToSave);
                        if (!TextUtils.isEmpty(savedPath)) {
                            File savedFile = new File(savedPath);
                            if (savedFile.exists() && savedFile.canRead() && savedFile.length() == origSize) {
                                if (fileLoader != null) {
                                    fileLoader.getFileDatabase().putPath(document.id, document.dc_id, dirType, 0, savedPath);
                                }
                                document.localPath = savedPath;
                                if (shouldDeleteInternalCache() && origFile != null && origFile.exists()
                                        && !origFile.getAbsolutePath().equals(savedPath)
                                        && !FileStreamLoadOperation.allStreams.containsKey(document.id)) {
                                    origFile.delete();
                                }
                            }
                        }
                    }
                } finally {
                    inFlightExports.remove(exportKey);
                }
            }, false, postDate);
        } else if (messageObject.isPhoto() && messageObject.putInDownloadsStore && DekogramConfig.AUTO_EXPORT_MEDIA) {
            if (finalFile == null || !finalFile.exists() || finalFile.length() <= 0 || isInPublicDekogramStorage(finalFile)) {
                return;
            }
            final String exportKey = "photo_" + finalFile.getAbsolutePath();
            if (!tryAcquireExportLock(exportKey)) {
                return;
            }
            long postDate = messageObject.messageOwner != null ? messageObject.messageOwner.date : 0;
            MediaController.saveFile(finalFile.getAbsolutePath(), ApplicationLoader.applicationContext, 0, null, "image/jpeg", uri -> inFlightExports.remove(exportKey), false, postDate);
        }
    }

    public static void applyDownloadBoost(org.telegram.messenger.FileLoadOperation op, boolean forceSmallChunk) {
        if (op == null || forceSmallChunk) {
            return;
        }
        int mode = DekogramConfig.getDownloadBoostMode();
        if (mode == DekogramConfig.DOWNLOAD_BOOST_OFF) {
            return;
        }
        op.downloadChunkSizeBig = 1024 * 512;
        op.downloadChunkSize = 1024 * 128;
        op.bigFileSizeFrom = 1024 * 1024;
        op.downloadChunkSizeAnimation = 1024 * 256;
        op.maxDownloadRequestsAnimation = 8;
        if (mode == DekogramConfig.DOWNLOAD_BOOST_FAST) {
            op.maxDownloadRequests = 8;
            op.maxDownloadRequestsBig = 8;
        } else {
            op.maxDownloadRequests = 12;
            op.maxDownloadRequestsBig = 12;
        }
    }
}
