package com.espacelib.common.util;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Central input validation. Every value that arrives from a CORBA call or
 * from the browser passes through here before it is used or stored.
 */
public final class Validator {

    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9_.-]{3,32}$");
    private static final Pattern FULL_NAME = Pattern.compile("^[\\p{L} .'-]{2,60}$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,180}\\.[A-Za-z]{2,24}$");
    private static final Pattern PHONE = Pattern.compile("^[+0-9 ().-]{6,20}$");
    private static final Pattern ROOM_ID = Pattern.compile("^[a-z0-9-]{2,40}$");
    private static final Pattern UUID = Pattern.compile(
        "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Pattern SENSOR_ID = Pattern.compile("^[a-z0-9-]{3,40}$");
    private static final Pattern IOR = Pattern.compile("^IOR:[0-9a-fA-F]{16,8000}$");

    public static final Set<String> CATEGORIES = Set.of("STUDENT", "TEACHER", "STAFF");
    public static final Set<String> ROOM_TYPES = Set.of("CONFERENCE", "MULTIMEDIA", "COMPUTER_LAB", "COMPUTER_OPEN", "MEETING", "READING", "LIBRARY", "OTHER");
    public static final int MIN_PASSWORD = 8;
    public static final int MAX_PASSWORD = 128;
    public static final int MAX_PURPOSE = 300;

    private Validator() {}

    public static String username(String s) {
        if (s == null || !USERNAME.matcher(s).matches()) {
            throw new ValidationException("Nom d'utilisateur : 3 à 32 caractères (minuscules, chiffres, _ . -)");
        }
        return s;
    }

    public static String fullName(String s) {
        if (s == null || !FULL_NAME.matcher(s.trim()).matches()) {
            throw new ValidationException("Nom complet invalide (2 à 60 lettres)");
        }
        return s.trim();
    }

    public static String email(String s) {
        if (s == null || s.length() > 254 || !EMAIL.matcher(s.trim()).matches()) {
            throw new ValidationException("Adresse e-mail invalide");
        }
        return s.trim().toLowerCase();
    }

    public static String phone(String s) {
        if (s == null || s.isBlank()) return "";
        if (!PHONE.matcher(s.trim()).matches()) throw new ValidationException("Numéro de téléphone invalide");
        return s.trim();
    }

    public static String category(String s) {
        if (s == null || !CATEGORIES.contains(s)) throw new ValidationException("Catégorie invalide");
        return s;
    }

    public static String password(String s) {
        if (s == null || s.length() < MIN_PASSWORD || s.length() > MAX_PASSWORD) {
            throw new ValidationException("Le mot de passe doit contenir au moins " + MIN_PASSWORD + " caractères");
        }
        boolean letter = false, digit = false;
        for (char c : s.toCharArray()) {
            if (Character.isLetter(c)) letter = true;
            if (Character.isDigit(c)) digit = true;
        }
        if (!letter || !digit) throw new ValidationException("Le mot de passe doit contenir des lettres et des chiffres");
        return s;
    }

    public static String roomId(String s) {
        if (s == null || !ROOM_ID.matcher(s).matches()) throw new ValidationException("Identifiant de salle invalide");
        return s;
    }

    public static String bookingId(String s) {
        if (s == null || !UUID.matcher(s).matches()) throw new ValidationException("Identifiant de réservation invalide");
        return s;
    }

    public static String token(String s) {
        if (s == null || !TOKEN.matcher(s).matches()) throw new ValidationException("Session invalide");
        return s;
    }

    public static String sensorId(String s) {
        if (s == null || !SENSOR_ID.matcher(s).matches()) throw new ValidationException("Identifiant de capteur invalide");
        return s;
    }

    public static String ior(String s) {
        if (s == null || !IOR.matcher(s.trim()).matches()) throw new ValidationException("Référence CORBA (IOR) invalide");
        return s.trim();
    }

    public static LocalDate date(String s) {
        try {
            if (s == null || s.length() != 10) throw new DateTimeParseException("bad", String.valueOf(s), 0);
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new ValidationException("Date invalide (format AAAA-MM-JJ)");
        }
    }

    public static int slot(int slot, int slotCount) {
        if (slot < 0 || slot >= slotCount) throw new ValidationException("Créneau invalide");
        return slot;
    }

    /** Free text (booking purpose, room description): length limit, no control characters. */
    public static String text(String s, int max, boolean required, String what) {
        if (s == null) s = "";
        s = s.trim();
        if (required && s.isEmpty()) throw new ValidationException(what + " obligatoire");
        if (s.length() > max) throw new ValidationException(what + " : " + max + " caractères maximum");
        for (char c : s.toCharArray()) {
            if (Character.isISOControl(c) && c != '\n') throw new ValidationException(what + " contient des caractères interdits");
        }
        return s;
    }

    public static int range(int v, int min, int max, String what) {
        if (v < min || v > max) throw new ValidationException(what + " doit être entre " + min + " et " + max);
        return v;
    }

    public static final class ValidationException extends RuntimeException {
        public ValidationException(String msg) {
            super(msg);
        }
    }
}
