package com.example.domain

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

sealed class DeltaPatchResult {
    data class Success(val targetSha256Hex: String, val outputSizeBytes: Long) : DeltaPatchResult()
    data class Failure(val reason: String) : DeltaPatchResult()
}

/**
 * Pure-Kotlin streaming applier for byte-exact `SFP1` binary delta patches produced by
 * `scripts/make_apk_patch.py`. Verifies SHA-256 of both the installed base APK and the
 * reconstructed target APK before returning success.
 */
object DeltaPatchApplier {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'F'.code.toByte(), 'P'.code.toByte(), '1'.code.toByte())
    private const val OP_COPY: Int = 1
    private const val OP_LITERAL_GZIP: Int = 2
    private const val MAX_TARGET_SIZE_BYTES = 700L * 1024L * 1024L
    private const val MAX_LITERAL_COMPRESSED_BYTES = 128 * 1024 * 1024
    private const val IO_BUF_SIZE = 64 * 1024

    fun sha256File(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(IO_BUF_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest()
    }

    fun apply(
        baseApk: File,
        patchFile: File,
        outputApk: File,
        expectedBaseVersionCode: Int? = null,
        expectedTargetVersionCode: Int? = null,
        onProgress: (Int) -> Unit = {}
    ): DeltaPatchResult {
        if (!baseApk.isFile || !baseApk.canRead()) {
            return DeltaPatchResult.Failure("Installed base APK is unreadable.")
        }
        if (!patchFile.isFile || patchFile.length() < 88L) {
            return DeltaPatchResult.Failure("Delta patch file is invalid or truncated.")
        }

        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(patchFile), IO_BUF_SIZE)).use { dis ->
                val magic = ByteArray(4)
                dis.readFully(magic)
                if (!magic.contentEquals(MAGIC)) {
                    return DeltaPatchResult.Failure("Invalid patch header (expected SFP1).")
                }

                val baseCode = dis.readInt()
                val targetCode = dis.readInt()
                if (expectedBaseVersionCode != null && baseCode != expectedBaseVersionCode) {
                    return DeltaPatchResult.Failure("Patch base version ($baseCode) does not match installed ($expectedBaseVersionCode).")
                }
                if (expectedTargetVersionCode != null && targetCode != expectedTargetVersionCode) {
                    return DeltaPatchResult.Failure("Patch target version ($targetCode) mismatch.")
                }

                val expectedBaseSha = ByteArray(32).also { dis.readFully(it) }
                val expectedTargetSha = ByteArray(32).also { dis.readFully(it) }
                val targetSize = dis.readLong()
                val opCount = dis.readInt()

                if (targetSize <= 0L || targetSize > MAX_TARGET_SIZE_BYTES) {
                    return DeltaPatchResult.Failure("Patch target size ($targetSize) is out of safe bounds.")
                }
                if (opCount <= 0 || opCount > 2_000_000) {
                    return DeltaPatchResult.Failure("Patch op count ($opCount) is out of safe bounds.")
                }

                // Verify installed APK matches expected base SHA-256 before copying offsets
                val actualBaseSha = sha256File(baseApk)
                if (!actualBaseSha.contentEquals(expectedBaseSha)) {
                    return DeltaPatchResult.Failure("Installed APK does not match patch base build.")
                }

                val baseLength = baseApk.length()
                val outMd = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(IO_BUF_SIZE)
                var written = 0L

                RandomAccessFile(baseApk, "r").use { raf ->
                    BufferedOutputStream(FileOutputStream(outputApk), IO_BUF_SIZE).use { out ->
                        for (i in 0 until opCount) {
                            val opType = dis.readUnsignedByte()
                            when (opType) {
                                OP_COPY -> {
                                    val srcOffset = dis.readLong()
                                    val length = dis.readLong()
                                    if (srcOffset < 0L || length < 0L || srcOffset > baseLength - length) {
                                        error("Patch COPY range out of bounds.")
                                    }
                                    if (written + length > targetSize) {
                                        error("Patch output exceeded target size.")
                                    }
                                    raf.seek(srcOffset)
                                    var remaining = length
                                    while (remaining > 0L) {
                                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                        val read = raf.read(buf, 0, toRead)
                                        if (read <= 0) error("Unexpected EOF reading base APK.")
                                        out.write(buf, 0, read)
                                        outMd.update(buf, 0, read)
                                        remaining -= read
                                        written += read
                                    }
                                }
                                OP_LITERAL_GZIP -> {
                                    val compLen = dis.readInt()
                                    if (compLen <= 0 || compLen > MAX_LITERAL_COMPRESSED_BYTES) {
                                        error("Patch literal block size out of bounds.")
                                    }
                                    val compressed = ByteArray(compLen)
                                    dis.readFully(compressed)
                                    GZIPInputStream(ByteArrayInputStream(compressed), IO_BUF_SIZE).use { gzip ->
                                        while (true) {
                                            val read = gzip.read(buf)
                                            if (read <= 0) break
                                            if (written + read > targetSize) {
                                                error("Patch decompressed literal exceeded target size.")
                                            }
                                            out.write(buf, 0, read)
                                            outMd.update(buf, 0, read)
                                            written += read
                                        }
                                    }
                                }
                                else -> error("Unknown patch op type: $opType")
                            }
                            if (i % 8 == 0 || i == opCount - 1) {
                                val pct = ((written * 100L) / targetSize).toInt().coerceIn(0, 100)
                                onProgress(pct)
                            }
                        }
                        out.flush()
                    }
                }

                if (written != targetSize) {
                    runCatching { outputApk.delete() }
                    return DeltaPatchResult.Failure("Reconstructed APK size mismatch ($written != $targetSize).")
                }
                val actualTargetSha = outMd.digest()
                if (!actualTargetSha.contentEquals(expectedTargetSha)) {
                    runCatching { outputApk.delete() }
                    return DeltaPatchResult.Failure("Reconstructed APK SHA-256 verification failed.")
                }

                DeltaPatchResult.Success(
                    targetSha256Hex = actualTargetSha.joinToString("") { "%02x".format(it) },
                    outputSizeBytes = written
                )
            }
        }.getOrElse { ex ->
            runCatching { outputApk.delete() }
            DeltaPatchResult.Failure(ex.message ?: "Failed to apply delta patch.")
        }
    }
}
