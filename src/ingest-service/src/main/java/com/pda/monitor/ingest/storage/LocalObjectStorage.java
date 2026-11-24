package com.pda.monitor.ingest.storage;

import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ApiException;
import com.pda.monitor.ingest.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 本地目录对象存储：流式写入、SHA-256 校验、大小上限与敏感扫描。
 */
@Component
public class LocalObjectStorage {

    private static final Logger LOG = LoggerFactory.getLogger(LocalObjectStorage.class);
    private static final int BUFFER_SIZE = 64 * 1024;

    private final Path baseDir;
    private final Path tmpDir;
    private final long maxBytes;

    public LocalObjectStorage(IngestProperties properties) {
        this.baseDir = Paths.get(properties.objectDir()).toAbsolutePath().normalize();
        this.tmpDir = baseDir.resolve(".tmp");
        this.maxBytes = properties.maxObjectBytes();
        try {
            Files.createDirectories(tmpDir);
        } catch (IOException ex) {
            throw new IllegalStateException("对象目录初始化失败", ex);
        }
    }

    public record StoredObject(String checksum, long sizeBytes) {
    }

    /**
     * 流式写入对象；校验和不符、命中敏感模式或超过上限时不落最终路径。
     */
    public StoredObject store(String objectKey, InputStream input, String expectedChecksum) {
        Path target = resolveSafe(objectKey);
        Path temp = createTemp();
        try (OutputStream output = Files.newOutputStream(temp)) {
            MessageDigest digest = newDigest();
            long size = copy(input, output, digest, new SensitiveScanner());
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(expectedChecksum)) {
                throw new ApiException(ErrorCode.CHECKSUM_MISMATCH, "对象校验和与内容不符");
            }
            Files.createDirectories(target.getParent());
            move(temp, target);
            return new StoredObject(actual, size);
        } catch (IOException ex) {
            throw storageError(ex);
        } finally {
            deleteQuietly(temp);
        }
    }

    /**
     * 校验输入流内容与校验和一致，不写入磁盘。
     */
    public void verify(InputStream input, String expectedChecksum) {
        try {
            MessageDigest digest = newDigest();
            copy(input, OutputStream.nullOutputStream(), digest, new SensitiveScanner());
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(expectedChecksum)) {
                throw new ApiException(ErrorCode.CHECKSUM_MISMATCH, "对象校验和与内容不符");
            }
        } catch (IOException ex) {
            throw storageError(ex);
        }
    }

    public boolean fileExists(String objectKey) {
        return Files.isRegularFile(resolveSafe(objectKey));
    }

    public Path pathOf(String objectKey) {
        return resolveSafe(objectKey);
    }

    /**
     * 删除对象文件；文件不存在视为成功，异常返回 false 供清理任务下轮重试。
     */
    public boolean deleteIfExists(String objectKey) {
        try {
            Files.deleteIfExists(resolveSafe(objectKey));
            return true;
        } catch (IOException ex) {
            LOG.warn("证据包删除失败，将在下一轮清理重试：objectKey={}", objectKey, ex);
            return false;
        }
    }

    private long copy(InputStream input, OutputStream output, MessageDigest digest, SensitiveScanner scanner)
            throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new ApiException(ErrorCode.OBJECT_TOO_LARGE, "对象过大");
            }
            if (scanner.hasSensitive(buffer, read)) {
                throw new ApiException(ErrorCode.SENSITIVE_CONTENT, "内含敏感内容");
            }
            digest.update(buffer, 0, read);
            output.write(buffer, 0, read);
        }
        return total;
    }

    private Path resolveSafe(String objectKey) {
        Path resolved = baseDir.resolve(objectKey).normalize();
        if (!resolved.startsWith(baseDir) || resolved.equals(baseDir)) {
            throw new ApiException(ErrorCode.BAD_BATCH, "对象键非法");
        }
        return resolved;
    }

    private Path createTemp() {
        try {
            return Files.createTempFile(tmpDir, "obj-", ".part");
        } catch (IOException ex) {
            throw storageError(ex);
        }
    }

    private void move(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deleteQuietly(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException ex) {
            LOG.warn("临时文件删除失败：{}", temp, ex);
        }
    }

    private MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", ex);
        }
    }

    private ApiException storageError(IOException ex) {
        LOG.error("对象存储读写失败", ex);
        return new ApiException(ErrorCode.STORAGE_UNAVAILABLE, ErrorCode.STORAGE_UNAVAILABLE.defaultMessage());
    }
}
