package com.genymobile.scrcpy;

import com.genymobile.scrcpy.util.Command;
import com.genymobile.scrcpy.util.Ln;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Owned by the cleanup process, so a dropped ADB connection also restores the previous size. */
final class DisplaySizeOverride {
    private static final Pattern OVERRIDE = Pattern.compile("Override size: ([0-9]+x[0-9]+)");
    private String previous;
    private String applied;

    private static String read() throws IOException, InterruptedException {
        String output = Command.execReadOutput("wm", "size");
        Matcher matcher = OVERRIDE.matcher(output);
        if (matcher.find()) {
            return matcher.group(1);
        }
        if (!output.trim().matches("Physical size: [0-9]+x[0-9]+")) {
            throw new IOException("Unrecognized wm size output");
        }
        return "reset";
    }

    void apply(int width, int height) {
        if (width < 200 || height < 200 || width > 8192 || height > 8192) {
            Ln.w("Unsupported physical display size");
            return;
        }
        try {
            String size = width + "x" + height;
            String current = read();
            if (size.equals(current) || (applied != null && !applied.equals(current))) {
                return;
            }
            if (applied == null) {
                previous = current;
            }
            Command.exec("wm", "size", size);
            applied = size;
        } catch (IOException | InterruptedException e) {
            Ln.w("Cannot resize physical display: " + e);
        }
    }

    void restore() {
        try {
            // Do not undo a change made outside this session.
            if (applied != null && applied.equals(read())) {
                Command.exec("wm", "size", previous);
            }
        } catch (IOException | InterruptedException e) {
            Ln.w("Cannot restore physical display: " + e);
        }
    }
}
