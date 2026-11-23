package org.chromium.net;

import java.io.IOException;

@SuppressWarnings("unused")
public abstract class CronetException extends IOException {
    protected CronetException(String message, Throwable cause) {
        super(message, cause);
    }
}
