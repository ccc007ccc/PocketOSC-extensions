package io.pocketosc.extensions;

/** Stable request and event identifiers shared by PocketOSC and extension providers. */
public final class ExtensionServiceProtocol {
    public static final int API_VERSION = 1;
    public static final String ACTION_BIND = "io.pocketosc.extension.BIND";
    public static final String EXTRA_EXTENSION_ID = "io.pocketosc.extension.ID";
    public static final String EXTRA_API_VERSION = "io.pocketosc.extension.API_VERSION";
    public static final String EXTRA_REQUEST_ID = "io.pocketosc.extension.REQUEST_ID";

    public static final int OPEN_RECOGNITION = 1;
    public static final int PUSH_AUDIO = 2;
    public static final int FINISH_RECOGNITION = 3;
    /** Cancels this request, including a pending translation, without interrupting other bindings. */
    public static final int CANCEL_REQUEST = 4;
    public static final int CANCEL_RECOGNITION = CANCEL_REQUEST;
    public static final int TRANSLATE = 5;
    public static final int EVENT_PARTIAL = 101;
    public static final int EVENT_FINAL = 102;
    public static final int EVENT_ERROR = 103;
    public static final int EVENT_TRANSLATION_RESULT = 104;

    private ExtensionServiceProtocol() { }
}
