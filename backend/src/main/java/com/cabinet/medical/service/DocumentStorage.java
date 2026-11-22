package com.cabinet.medical.service;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Stores already-encrypted document files under random keys (never derived from user input) in
 * {@code app.documents.storage-dir}. Startup fails if the folder cannot be created or written.
 */
@Component
public class DocumentStorage {

    private static final Pattern KEY = Pattern.compile("[0-9a-f]{32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private DocumentProperties props;

    private Path root;

    @PostConstruct
    void init() {
        this.root = Path.of(props.storageDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create the document storage folder (app.documents.storage-dir)", e);
        }
        if (!Files.isDirectory(root) || !Files.isWritable(root)) {
            throw new IllegalStateException("The document storage folder (app.documents.storage-dir) is not writable");
        }
    }

    public static String newKey() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** Writes atomically (temporary file, then move), so a crash never leaves a half-written document. */
    public void write(String key, byte[] encrypted) {
        Path target = path(key);
        try {
            Path temp = Files.createTempFile(root, "upload-", ".tmp");
            try {
                Files.write(temp, encrypted);
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Document could not be stored", e);
        }
    }

    public byte[] read(String key) {
        try {
            return Files.readAllBytes(path(key));
        } catch (IOException e) {
            throw new UncheckedIOException("Document file could not be read", e);
        }
    }

    /** Raw bytes on disk (tests check they are not readable as plaintext). */
    Path path(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return root.resolve(key + ".enc");
    }
}
