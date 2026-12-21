package com.espacelib.server;

/** Business errors raised by the server logic; the servant turns them into CORBA exceptions. */
public final class Errors {

    private Errors() {}

    /** The slot is already booked (-> CORBA SlotTaken). */
    public static final class SlotTakenError extends RuntimeException {
        public SlotTakenError(String m) { super(m); }
    }

    /** Not logged in, session expired, or role not allowed (-> CORBA NotAuthorized). */
    public static final class NotAuthorizedError extends RuntimeException {
        public NotAuthorizedError(String m) { super(m); }
    }

    /** Wrong credentials or account locked (-> CORBA AuthFailed). */
    public static final class AuthFailedError extends RuntimeException {
        public AuthFailedError(String m) { super(m); }
    }
}
