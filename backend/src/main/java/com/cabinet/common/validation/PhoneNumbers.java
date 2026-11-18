package com.cabinet.common.validation;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import java.util.regex.Pattern;

/**
 * Phone numbers are stored in E.164 form: '+', a non-zero first digit, at most 15 digits in total
 * ({@code ^\+[1-9][0-9]{0,14}$}, the same rule as the database CHECK). On top of the syntax, the application
 * asks libphonenumber whether the number is a <em>possible</em> number for its country (length check).
 */
public final class PhoneNumbers {

    public static final String MESSAGE = "must be an international phone number in E.164 format, for example +21612345678";
    private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{0,14}");
    private static final PhoneNumberUtil UTIL = PhoneNumberUtil.getInstance();

    private PhoneNumbers() {
    }

    public static boolean isE164Syntax(String phone) {
        return phone != null && E164.matcher(phone).matches();
    }

    public static boolean isValid(String phone) {
        if (!isE164Syntax(phone)) {
            return false;
        }
        try {
            return UTIL.isPossibleNumber(UTIL.parse(phone, null));
        } catch (NumberParseException e) {
            return false;
        }
    }
}
