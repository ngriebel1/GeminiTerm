package geminiTerm;

import java.io.IOException;

public class GeminiTerm {

    /*
        Possible arguments:
            * --fontSize (-f): Set font size of the terminal text
     */
    public static void main(String[] args) throws IOException {
        int fontSize = 14;

        // Look for arguments
        for (int x = 0; x < args.length; x++) {
            switch (args[x]) {
                case "--fontSize":
                case "-f":
                    try {
                        // Attempt to convert the second argument to an integer
                        // (should be a font size -- if not, catch catches)
                        fontSize = Integer.parseInt(args[x + 1]);

                        // At this point, successful integer parse occurred.
                        // Move to the next argument since we handled x+1 already
                        x += 2;
                    } catch (final NumberFormatException e) {
                        // Indicate default font size used due to invalid font size received
                        System.err.println("[" + TerminalInterface.getFormattedTime(GeminiInterface.currentTime.instant())
                                + GeminiInterface.RED + "  ERROR" + GeminiInterface.RESET
                                + "]: '" + args[x + 1] + "' is not a valid font size. Default of size 14 used."
                        );
                    }
                    break;
            }
        }

        // Create our Gemini Interface & Terminal Interface
        GeminiInterface geminiInterface = new GeminiInterface();
        TerminalInterface terminalInterface = new TerminalInterface(fontSize, geminiInterface);

        // Create a display thread to decouple Lanterna's startup from main
        Thread displayThread = new Thread(() -> {
            terminalInterface.initializeInterface();
            System.out.println("[" + TerminalInterface.getFormattedTime(GeminiInterface.currentTime.instant())
                    + GeminiInterface.GREEN
                    + "  SUCCESS"
                    + GeminiInterface.RESET
                    + "]: Terminal thread started successfully. ");
        });

        // Start our display thread
        displayThread.start();

        // NOTE: Due to the way that this project has been laid out,
        // we do not require a main loop. Everything has been laid out
        // to rely on threads that are either created implicitly, or are
        // created using lambdas which utilize immediate .start() functionality.
        // (For example: when a key is pressed, a lambda thread is .start()'ed
        // to handle the key. All other screen drawing is done using implicit
        // threads that are created by Lanterna internally. Gemini's response
        // retrieval system operates on a lambda thread that utilizes immediate
        // .start(), and applies it's output to the output buffer which is
        // essentially polled every so often. ~NJG
        //
        // I hope the code is not too sloppy -- I agree I definitely could have
        //     structured my approach a little better, but I'm happy that I was
        //     able to get the project up and going and was able to make it look
        //     and function so nice.  ~NJG
        //
        // Thank you very much for an excellent class. this one was lots of fun!
        //      (PS... I'll be looking for work come June '27...)
        //      ~NJG (Nicholas Jordan Griebel, 12/18/2026 @ 7:32:30 PM)
    }
}

