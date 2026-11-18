package com.cabinet.common.crypto;

import jakarta.persistence.AttributeConverter;

/**
 * Base JPA converter for an encrypted text column. Phase 4 declares one subclass per column so that the
 * column name is bound into the ciphertext, for example:
 * <pre>
 * &#64;Converter
 * public class ConsultationNotesConverter extends EncryptedStringConverter {
 *     public ConsultationNotesConverter(FieldEncryptor encryptor) { super(encryptor, "consultation.notes"); }
 * }
 * </pre>
 * Spring Boot lets Hibernate obtain converters from the application context, so the constructor is injected.
 */
public abstract class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final FieldEncryptor encryptor;
    private final String column;

    protected EncryptedStringConverter(FieldEncryptor encryptor, String column) {
        this.encryptor = encryptor;
        this.column = column;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return encryptor.encrypt(attribute, column);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return encryptor.decrypt(dbData, column);
    }
}
