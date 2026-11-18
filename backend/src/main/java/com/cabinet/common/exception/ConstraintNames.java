package com.cabinet.common.exception;

import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the name of the database constraint behind a failure: Hibernate's extracted name, or the constraint field of
 * PostgreSQL's error (also set for exclusion constraints and by triggers using {@code RAISE ... USING CONSTRAINT}).
 * The PostgreSQL driver is only on the runtime classpath, so its error object is read reflectively.
 */
public final class ConstraintNames {

    private ConstraintNames() {
    }

    /** All constraint names found in the cause chain, Hibernate's first. */
    public static List<String> of(Throwable ex) {
        List<String> names = new ArrayList<>();
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException hibernate
                    && hibernate.getConstraintName() != null) {
                names.add(hibernate.getConstraintName());
            }
            if (t instanceof SQLException sql) {
                String fromServer = serverConstraint(sql);
                if (fromServer != null) {
                    names.add(fromServer);
                }
            }
        }
        return names;
    }

    public static boolean contains(Throwable ex, String constraint) {
        return of(ex).contains(constraint);
    }

    private static String serverConstraint(SQLException sql) {
        try {
            Method getMessage = sql.getClass().getMethod("getServerErrorMessage");
            Object message = getMessage.invoke(sql);
            if (message == null) {
                return null;
            }
            Object constraint = message.getClass().getMethod("getConstraint").invoke(message);
            return constraint instanceof String s && !s.isBlank() ? s : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
