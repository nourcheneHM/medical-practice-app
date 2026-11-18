package com.cabinet.common.crypto;

/**
 * Failure to decrypt a stored value. Subclasses distinguish a header problem (detected before any
 * decryption) from an authentication failure of the cipher. Messages never contain plaintext or keys.
 */
public class EncryptionException extends RuntimeException {

    public EncryptionException(String message) {
        super(message);
    }

    public EncryptionException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The stored value is not in the {@code <format>:<keyId>:<payload>} form, or the payload is too short. */
    public static class MalformedValueException extends EncryptionException {
        public MalformedValueException(String message) {
            super(message);
        }
    }

    /** The format version in the header is not supported (layer 1). */
    public static class UnsupportedFormatException extends EncryptionException {
        public UnsupportedFormatException(String format) {
            super("Unsupported encryption format: " + format);
        }
    }

    /** The key id in the header is not in the keyring: an old key is probably missing (layer 1). */
    public static class UnknownKeyException extends EncryptionException {
        public UnknownKeyException(String keyId) {
            super("Encryption key '" + keyId + "' is not in the keyring. If it is a retired key, it must be restored "
                    + "to read this value.");
        }
    }

    /** GCM authentication failed: tampered value, wrong column, or a modified header (layer 2). */
    public static class AuthenticationFailedException extends EncryptionException {
        public AuthenticationFailedException(Throwable cause) {
            super("Encrypted value failed authentication (tampered, moved to another column, or header modified)",
                    cause);
        }
    }
}
