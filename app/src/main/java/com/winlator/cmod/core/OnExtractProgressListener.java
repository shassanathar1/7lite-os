package com.winlator.cmod.core;

public interface OnExtractProgressListener {

    void onProgress(
            String entryName,
            long bytesExtracted,
            long totalBytes
    );
}
