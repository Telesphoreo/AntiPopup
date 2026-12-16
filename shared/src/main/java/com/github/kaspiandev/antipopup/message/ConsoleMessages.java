package com.github.kaspiandev.antipopup.message;

import java.util.Arrays;
import java.util.function.Consumer;

public class ConsoleMessages {

    private ConsoleMessages() {}

    public static final String[] BLOCKING_REPORTS_UNSUPPORTED = {
            "Blocking chat reports was enabled but your server",
            "version doesn't support it. Exiting."
    };

    public static final String[] ASK_SETUP = {
            "Automatic setup is off. To disable enforce-secure-profile and restart, run antipopup setup."
    };

    public static final String[] SETUP_SUCCESS = {
            "AntiPopup disabled enforce-secure-profile in server.properties.",
            "AntiPopup will request a restart in five seconds."
    };

    public static final String[] EXPERIMENTAL_SUPPORT = {
            "Enabling experimental 1.20.2 support!",
            "Report any issues on github!"
    };

    public static void log(String[] lines, Consumer<String> lambda) {
        Arrays.stream(lines).forEach(lambda);
    }

}
