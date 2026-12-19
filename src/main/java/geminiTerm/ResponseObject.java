package geminiTerm;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ResponseObject {
    private final String responseString;
    private final List<String> responseStringLines;
    private final Instant timeReceived;

    public ResponseObject(final String responseString, final Instant timeReceived) {
        //Convert the response string's formatting from Markdown to ANSI
        this.responseString = markdownToANSI(responseString);

        // Set our time received
        this.timeReceived = timeReceived;

        // Initialize the response lines list
        responseStringLines = new ArrayList<String>();

        // Get each line of the response string
        responseStringLines.addAll(Arrays.asList(this.responseString.split("\\R")));
    }

    // Converts Markdown formatting to terminal-friendly ANSI formatting
    // PS: I'm never touching REGEX ever again. There is NOTHING regular
    //      about those expressions. :'(
    public String markdownToANSI(String input) {
        return input.replaceAll("(?m)^```.*$", "")
                .replaceAll("`([^`]+)`", "\u001b[36m$1\u001b[39m")
                .replaceAll("(?m)^#{1,6}\\s+(.+)$", "\u001b[1;33m$1\u001b[0m")
                .replaceAll("(?m)^\\s*[*\\-]\\s+", "  • ")
                .replaceAll("\\*{3}(.+?)\\*{3}", "\u001b[1;3m$1\u001b[22;23m")
                .replaceAll("\\*{2}(.+?)\\*{2}", "\u001b[1m$1\u001b[22m")
                .replaceAll("(?<!\\*)\\*(?![\\s*])(.+?)(?<![\\s*])\\*(?!\\*)", "\u001b[3m$1\u001b[23m");
    }

    public List<String> getResponseStringLines() { return responseStringLines; }
    public String getResponseString() {
        return responseString;
    }
    public Instant getTimeReceived() {
        return timeReceived;
    }
}
