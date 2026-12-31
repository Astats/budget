package com.astats.budget.transfer.web;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** The name of an uploaded file, only to be shown to the user. Never use it as a path. */
final class UploadName {

    static final int MAX_LENGTH = 100;

    private static final String UNKNOWN = "import.csv";

    /** Some browsers sent the whole path. Control and format characters could make the name look like another. */
    private static final Pattern FOLDERS = Pattern.compile("^.*[/\\\\]", Pattern.DOTALL);

    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private UploadName() {}

    static String clean(@Nullable String sent) {
        if (sent == null) {
            return UNKNOWN;
        }
        String name = INVISIBLE
                .matcher(FOLDERS.matcher(sent).replaceFirst(""))
                .replaceAll("")
                .strip();
        if (name.length() > MAX_LENGTH) {
            int end = Character.isHighSurrogate(name.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
            name = name.substring(0, end);
        }
        return name.isEmpty() ? UNKNOWN : name;
    }
}
