package com.amilenafrica.icca.source;

/** A problem talking to a survey platform. The message is safe to show to administrators (no payloads). */
public class SourceException extends RuntimeException {
    public SourceException(String message) { super(message); }
    public SourceException(String message, Throwable cause) { super(message, cause); }
}
