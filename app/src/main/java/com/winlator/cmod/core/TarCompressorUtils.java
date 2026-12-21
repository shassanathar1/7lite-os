package com.winlator.cmod.core;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.ArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public abstract class TarCompressorUtils {
    public enum Type {XZ, ZSTD}

    public interface ExclusionFilter {
        boolean shouldInclude(File file);
    }

    private static void addFile(
            ArchiveOutputStream tar,
            File file,
            String entryName
    ) {
        try {
            tar.putArchiveEntry(
                    tar.createArchiveEntry(file, entryName)
            );

            try (BufferedInputStream inStream =
                         new BufferedInputStream(
                                 new FileInputStream(file),
                                 StreamUtils.BUFFER_SIZE
                         )) {
                StreamUtils.copy(inStream, tar);
            }

            tar.closeArchiveEntry();

        } catch (Exception ignored) {
        }
    }

    private static void addLinkFile(
            ArchiveOutputStream tar,
            File file,
            String entryName
    ) {
        try {
            TarArchiveEntry entry =
                    new TarArchiveEntry(
                            entryName,
                            TarConstants.LF_SYMLINK
                    );

            entry.setLinkName(FileUtils.readSymlink(file));
            tar.putArchiveEntry(entry);
            tar.closeArchiveEntry();

        } catch (Exception ignored) {
        }
    }

    private static void addDirectory(
            ArchiveOutputStream tar,
            File folder,
            String basePath,
            ExclusionFilter filter
    ) throws IOException {

        File[] files = folder.listFiles();

        if (files == null) return;

        for (File file : files) {
            if (filter != null && !filter.shouldInclude(file)) {
                continue;
            }

            if (FileUtils.isSymlink(file)) {
                addLinkFile(
                        tar,
                        file,
                        basePath + file.getName()
                );

            } else if (file.isDirectory()) {
                String entryName =
                        basePath + file.getName() + "/";

                tar.putArchiveEntry(
                        tar.createArchiveEntry(folder, entryName)
                );

                tar.closeArchiveEntry();

                addDirectory(
                        tar,
                        file,
                        entryName,
                        filter
                );

            } else {
                addFile(
                        tar,
                        file,
                        basePath + file.getName()
                );
            }
        }
    }

    public static void compress(
            Type type,
            File file,
            File destination,
            int level
    ) {
        compress(
                type,
                new File[]{file},
                destination,
                level,
                null
        );
    }

    public static void compress(
            Type type,
            File file,
            File destination,
            int level,
            ExclusionFilter filter
    ) {
        compress(
                type,
                new File[]{file},
                destination,
                level,
                filter
        );
    }

    public static void compress(
            Type type,
            File[] files,
            File destination,
            int level,
            ExclusionFilter filter
    ) {
        try (
                OutputStream outStream =
                        getCompressorOutputStream(
                                type,
                                destination,
                                level
                        );
                TarArchiveOutputStream tar =
                        new TarArchiveOutputStream(outStream)
        ) {
            tar.setLongFileMode(
                    TarArchiveOutputStream.LONGFILE_GNU
            );

            for (File file : files) {
                if (filter != null && !filter.shouldInclude(file)) {
                    continue;
                }

                if (FileUtils.isSymlink(file)) {
                    addLinkFile(tar, file, file.getName());

                } else if (file.isDirectory()) {
                    String basePath = file.getName() + "/";

                    tar.putArchiveEntry(
                            tar.createArchiveEntry(file, basePath)
                    );

                    tar.closeArchiveEntry();

                    addDirectory(
                            tar,
                            file,
                            basePath,
                            filter
                    );

                } else {
                    addFile(tar, file, file.getName());
                }
            }

            tar.finish();

        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static boolean extract(
            Type type,
            Context context,
            String assetFile,
            File destination
    ) {
        return extract(
                type,
                context,
                assetFile,
                destination,
                null
        );
    }

    public static boolean extract(
            Type type,
            Context context,
            String assetFile,
            File destination,
            OnExtractFileListener listener
    ) {
        try {
            return extract(
                    type,
                    context.getAssets().open(assetFile),
                    destination,
                    listener
            );
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean extract(
            Type type,
            Context context,
            Uri source,
            File destination
    ) {
        return extract(type, context, source, destination, null);
    }

    public static boolean extract(
            Type type,
            Context context,
            Uri source,
            File destination,
            OnExtractFileListener listener
    ) {
        if (source == null) return false;

        try {
            if (source.toString().startsWith("/")) {
                return extract(
                        type,
                        new FileInputStream(source.toString()),
                        destination,
                        listener
                );
            }

            return extract(
                    type,
                    context.getContentResolver()
                            .openInputStream(source),
                    destination,
                    listener
            );

        } catch (FileNotFoundException e) {
            return false;
        }
    }

    public static boolean extract(
            Type type,
            File source,
            File destination
    ) {
        return extract(type, source, destination, null);
    }

    public static boolean extract(
            Type type,
            InputStream source,
            File destination
    ) {
        return extract(type, source, destination, null);
    }

    public static boolean extract(
            Type type,
            File source,
            File destination,
            OnExtractFileListener listener
    ) {
        if (source == null || !source.isFile()) return false;

        try {
            return extract(
                    type,
                    new BufferedInputStream(
                            new FileInputStream(source),
                            StreamUtils.BUFFER_SIZE
                    ),
                    destination,
                    listener
            );
        } catch (FileNotFoundException e) {
            return false;
        }
    }

    private static boolean extract(
            Type type,
            InputStream source,
            File destination,
            OnExtractFileListener listener
    ) {
        if (source == null) return false;

        try (
                InputStream inStream =
                        getCompressorInputStream(type, source);
                ArchiveInputStream archive =
                        new TarArchiveInputStream(inStream)
        ) {
            TarArchiveInputStream tar =
                    (TarArchiveInputStream) archive;

            TarArchiveEntry entry;

            while ((entry = tar.getNextTarEntry()) != null) {
                if (!tar.canReadEntryData(entry)) continue;

                File file =
                        new File(destination, entry.getName());

                if (listener != null) {
                    file = listener.onExtractFile(
                            file,
                            entry.getSize()
                    );

                    if (file == null) continue;
                }

                if (entry.isDirectory()) {
                    if (!file.isDirectory() && !file.mkdirs()) {
                        return false;
                    }

                } else if (entry.isSymbolicLink()) {
                    File parent = file.getParentFile();

                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }

                    FileUtils.symlink(
                            entry.getLinkName(),
                            file.getAbsolutePath()
                    );

                } else {
                    File parent = file.getParentFile();

                    if (parent != null && !parent.exists()
                            && !parent.mkdirs()) {
                        return false;
                    }

                    try (BufferedOutputStream output =
                                 new BufferedOutputStream(
                                         new FileOutputStream(file),
                                         StreamUtils.BUFFER_SIZE
                                 )) {

                        if (!StreamUtils.copy(tar, output)) {
                            return false;
                        }
                    }
                }

                FileUtils.chmod(file, 0771);
            }

            return true;

        } catch (IOException e) {
            Log.e("TarCompressorUtils",
                    "Extraction failed", e);
            return false;
        }
    }

    /*
     * Calculates the total regular-file size before extraction.
     * The archive is decompressed once for counting and again
     * for the actual extraction.
     */
    private static long calculateUncompressedSize(
            Type type,
            File source
    ) throws IOException {

        long total = 0;

        try (
                InputStream fileInput =
                        new BufferedInputStream(
                                new FileInputStream(source),
                                StreamUtils.BUFFER_SIZE
                        );
                InputStream compressed =
                        getCompressorInputStream(type, fileInput);
                TarArchiveInputStream tar =
                        new TarArchiveInputStream(compressed)
        ) {
            TarArchiveEntry entry;

            while ((entry = tar.getNextTarEntry()) != null) {
                if (tar.canReadEntryData(entry)
                        && entry.isFile()
                        && entry.getSize() > 0) {
                    total += entry.getSize();
                }
            }
        }

        return total;
    }

    /*
     * Progress-aware extraction used by SmartX runtime installer.
     */
    public static boolean extractWithProgress(
            Type type,
            File source,
            File destination,
            OnExtractProgressListener listener
    ) {
        if (source == null || !source.isFile()) {
            return false;
        }

        try {
            if (!destination.exists() && !destination.mkdirs()) {
                return false;
            }

            final long totalBytes =
                    calculateUncompressedSize(type, source);

            long completedBytes = 0;

            try (
                    InputStream fileInput =
                            new BufferedInputStream(
                                    new FileInputStream(source),
                                    StreamUtils.BUFFER_SIZE
                            );
                    InputStream compressed =
                            getCompressorInputStream(type, fileInput);
                    TarArchiveInputStream tar =
                            new TarArchiveInputStream(compressed)
            ) {
                TarArchiveEntry entry;

                byte[] buffer = new byte[64 * 1024];

                while ((entry = tar.getNextTarEntry()) != null) {
                    if (!tar.canReadEntryData(entry)) continue;

                    File file =
                            new File(destination, entry.getName());

                    String rootPath =
                            destination.getCanonicalPath()
                                    + File.separator;

                    String filePath =
                            file.getCanonicalPath();

                    if (!filePath.startsWith(rootPath)
                            && !filePath.equals(
                                    destination.getCanonicalPath()
                            )) {
                        throw new IOException(
                                "Unsafe archive path: "
                                        + entry.getName()
                        );
                    }

                    if (entry.isDirectory()) {
                        if (!file.isDirectory() && !file.mkdirs()) {
                            return false;
                        }

                    } else if (entry.isSymbolicLink()) {
                        File parent = file.getParentFile();

                        if (parent != null && !parent.exists()
                                && !parent.mkdirs()) {
                            return false;
                        }

                        FileUtils.symlink(
                                entry.getLinkName(),
                                file.getAbsolutePath()
                        );

                    } else {
                        File parent = file.getParentFile();

                        if (parent != null && !parent.exists()
                                && !parent.mkdirs()) {
                            return false;
                        }

                        try (BufferedOutputStream output =
                                     new BufferedOutputStream(
                                             new FileOutputStream(file),
                                             StreamUtils.BUFFER_SIZE
                                     )) {

                            int count;

                            while ((count = tar.read(buffer)) != -1) {
                                output.write(buffer, 0, count);
                                completedBytes += count;

                                if (listener != null) {
                                    listener.onProgress(
                                            entry.getName(),
                                            completedBytes,
                                            totalBytes
                                    );
                                }
                            }

                            output.flush();
                        }
                    }

                    FileUtils.chmod(file, 0771);
                }
            }

            if (listener != null) {
                listener.onProgress(
                        "Complete",
                        totalBytes,
                        totalBytes
                );
            }

            return true;

        } catch (Exception e) {
            Log.e(
                    "TarCompressorUtils",
                    "Progress extraction failed",
                    e
            );
            return false;
        }
    }

    private static InputStream getCompressorInputStream(
            Type type,
            InputStream source
    ) throws IOException {

        if (type == Type.XZ) {
            return new XZCompressorInputStream(source);
        }

        if (type == Type.ZSTD) {
            return new ZstdCompressorInputStream(source);
        }

        throw new IOException("Unsupported compression type");
    }

    private static OutputStream getCompressorOutputStream(
            Type type,
            File destination,
            int level
    ) throws IOException {

        if (type == Type.XZ) {
            return new XZCompressorOutputStream(
                    new BufferedOutputStream(
                            new FileOutputStream(destination),
                            StreamUtils.BUFFER_SIZE
                    ),
                    level
            );
        }

        if (type == Type.ZSTD) {
            return new ZstdCompressorOutputStream(
                    new BufferedOutputStream(
                            new FileOutputStream(destination),
                            StreamUtils.BUFFER_SIZE
                    ),
                    level
            );
        }

        throw new IOException("Unsupported compression type");
    }

    public static void archive(
            File[] files,
            File destination,
            ExclusionFilter filter
    ) {
        try (
                OutputStream output =
                        new BufferedOutputStream(
                                new FileOutputStream(destination),
                                StreamUtils.BUFFER_SIZE
                        );
                TarArchiveOutputStream tar =
                        new TarArchiveOutputStream(output)
        ) {
            tar.setLongFileMode(
                    TarArchiveOutputStream.LONGFILE_GNU
            );

            for (File file : files) {
                if (filter != null && !filter.shouldInclude(file)) {
                    continue;
                }

                if (FileUtils.isSymlink(file)) {
                    addLinkFile(tar, file, file.getName());

                } else if (file.isDirectory()) {
                    String basePath = file.getName() + "/";

                    tar.putArchiveEntry(
                            tar.createArchiveEntry(file, basePath)
                    );

                    tar.closeArchiveEntry();

                    addDirectory(
                            tar,
                            file,
                            basePath,
                            filter
                    );

                } else {
                    addFile(tar, file, file.getName());
                }
            }

            tar.finish();

        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static boolean extractTar(
            File source,
            File destination,
            OnExtractFileListener listener
    ) {
        if (source == null || !source.isFile()) return false;

        try (
                InputStream input =
                        new BufferedInputStream(
                                new FileInputStream(source),
                                StreamUtils.BUFFER_SIZE
                        );
                TarArchiveInputStream tar =
                        new TarArchiveInputStream(input)
        ) {
            TarArchiveEntry entry;
            String topLevelDirectory = null;

            while ((entry = tar.getNextTarEntry()) != null) {
                if (!tar.canReadEntryData(entry)) continue;

                String entryName = entry.getName();

                if (topLevelDirectory == null) {
                    if (entry.isDirectory()) {
                        topLevelDirectory = entryName;
                        continue;
                    }
                    topLevelDirectory = "";
                }

                if (entryName.contains("/tmp/")) {
                    Log.d(
                            "RestoreOp",
                            "Skipping tmp directory: " + entryName
                    );
                    continue;
                }

                String adjustedName =
                        entryName.replaceFirst(
                                "^" + topLevelDirectory,
                                ""
                        );

                File file =
                        new File(destination, adjustedName);

                if (listener != null) {
                    file = listener.onExtractFile(
                            file,
                            entry.getSize()
                    );

                    if (file == null) continue;
                }

                if (entry.isDirectory()) {
                    if (!file.isDirectory() && !file.mkdirs()) {
                        return false;
                    }

                } else if (entry.isSymbolicLink()) {
                    File parent = file.getParentFile();

                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }

                    FileUtils.symlink(
                            entry.getLinkName(),
                            file.getAbsolutePath()
                    );

                } else {
                    File parent = file.getParentFile();

                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }

                    try (BufferedOutputStream output =
                                 new BufferedOutputStream(
                                         new FileOutputStream(file),
                                         StreamUtils.BUFFER_SIZE
                                 )) {
                        if (!StreamUtils.copy(tar, output)) {
                            return false;
                        }
                    }
                }

                FileUtils.chmod(file, 0771);
            }

            return true;

        } catch (IOException e) {
            Log.e(
                    "RestoreOp",
                    "Failed to extract tar file",
                    e
            );
            return false;
        }
    }
}
