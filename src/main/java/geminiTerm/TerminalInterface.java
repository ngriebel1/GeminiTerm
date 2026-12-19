package geminiTerm;

// Lanterna imports
import com.googlecode.lanterna.TerminalPosition;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TextColor;
import com.googlecode.lanterna.graphics.TextGraphics;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.screen.Screen;
import com.googlecode.lanterna.screen.TerminalScreen;
import com.googlecode.lanterna.terminal.DefaultTerminalFactory;
import com.googlecode.lanterna.terminal.Terminal;
import com.googlecode.lanterna.terminal.swing.SwingTerminalFontConfiguration;

// Java imports
import java.awt.Font;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.io.IOException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class TerminalInterface {
    private DefaultTerminalFactory factory;
    private Terminal terminal;
    Screen screen;          // The primary display area
    TextGraphics graphics;  // The graphics painter

    // Output buffer printing area
    private List<ResponseObject> outputBuffer;
    private TerminalPosition outputAreaStartLocation;
    private TerminalSize outputAreaSize;
    private TextGraphics outputArea;
    private int scrollOffset;

    // Input buffer printing area
    private List<String> inputBuffer;           // Note: inputBuffer has been used only for concatenation of histories in responses to gemini
    private List<String> inputScrollBuffer;     // Note: inputScrollBuffer is used to store lines from the split version of currentInputLine (for scrolling)
    private StringBuilder currentInputLine;
    private TerminalPosition inputAreaStartLocation;
    private TerminalSize inputAreaSize;
    private TextGraphics inputArea;

    // Status bar printing area
    private StringBuilder statusBarBuffer;
    private TerminalPosition statusBarAreaStartLocation;
    private TerminalSize statusBarAreaSize;
    private TextGraphics statusBarArea;

    // Lock object to prevent screen access issues
    private final Object lockObject = new Object();

    // Input cursor control variables
    private TerminalPosition cursorStartPosition;
    private TerminalPosition currentCursorPosition;
    private int cursorIndex;

    // The gemini interface
    GeminiInterface geminiInterface;
    // A volatile boolean representing waiting for a response or not
    volatile public boolean isAwaitingResponse = false;
    // Our full history buffer
    StringBuilder fullHistory = new StringBuilder();

    // Characters involved in forming the "awaiting response" spinner
    char[] spinnerFrames = {
            '⠋', '⠙', '⠹', '⠹', '⠼',
            '⠴', '⠦', '⠧', '⠇', '⠏'
    };

    // Line-drawing characters (change em if you don't like em)
    private final char HORIZONTAL_CHAR = '═';
    private final char VERTICAL_CHAR = '║';
    private final char ALT_VERTICAL_CHAR = '│';

    // Some colors to use in the UI
    public static final String BLACK = "\u001b[30m";
    public static final String RED = "\u001b[31m";
    public static final String GREEN = "\u001b[32m";
    public static final String GREEN_BRIGHT = "\u001b[1;32m";
    public static final String YELLOW = "\u001b[33m";
    public static final String BLUE = "\u001b[34m";
    public static final String BRIGHT_BLUE = "\u001b[38;5;12m";
    public static final String BABY_BLUE = "\u001b[38;5;117m";
    public static final String MAGENTA = "\u001b[35m";
    public static final String CYAN = "\u001b[36m";
    public static final String WHITE = "\u001b[37m";
    public static final String RESET = "\u001b[0m";

    // Primary constructor
    public TerminalInterface(final int fontSize, GeminiInterface geminiInterface) {
        try {
            // Set our GeminiInterface reference
            this.geminiInterface = geminiInterface;

            // Set up our buffers
            outputBuffer = new ArrayList<ResponseObject>();
            inputBuffer = new ArrayList<String>();
            inputScrollBuffer = new ArrayList<String>();
            currentInputLine = new StringBuilder();

            // Get a custom font set up so we don't have to use the ugly terminal default font
            Font customFont = new Font("Cascadia Mono", Font.PLAIN, fontSize);
            SwingTerminalFontConfiguration fontConfig = SwingTerminalFontConfiguration.newInstance(customFont);

            // Create our screen using a terminal factory (rather than just screen.createScreen() )
            // This allows me to set the default size of the startup/minimized window
            factory = new DefaultTerminalFactory();
            factory.setTerminalEmulatorFontConfiguration(fontConfig);
            factory.setInitialTerminalSize(new TerminalSize(140, 40));
            terminal = factory.createTerminal();
            screen = new TerminalScreen(terminal);

            initializeInterface();
        } catch (final IOException e) {
            System.err.println("[" + getFormattedTime(GeminiInterface.currentTime.instant())
                    + GeminiInterface.RED + "  Error" + GeminiInterface.RESET + "]: "
                    + "Exception encountered while trying to create the terminal screen - "
                    + GeminiInterface.RED + "FATAL" + GeminiInterface.RESET);
            System.err.println(e.getMessage());

            // Indicate terminal screen creation error with -2 errno
            System.exit(-2);
        }
    }

    public void initializeInterface() {
        try {
            screen.startScreen();
            screen.doResizeIfNecessary();

            recalculateLayout();
            drawInputString(" ");
            //redrawStatusBarString();
            statusBarBuffer = new StringBuilder();

            // Lambda function that adjusts the rectangle widths/heights upon window resizing
            terminal.addResizeListener((term, newSize) -> {
                synchronized (lockObject) {
                    // Get new terminal window size
                    screen.doResizeIfNecessary();

                    // Clear the screen
                    screen.clear();

                    // Get and set up our new sizes
                    recalculateLayout();

                    // Move our cursor to the beginning of the input area
                    screen.setCursorPosition(cursorStartPosition);
                    cursorIndex = 0;

                    // Redraws
                    drawBorders();
                    redrawOutputBuffer();
                    drawInputString(currentInputLine.toString());
                    redrawStatusBarString(TextColor.ANSI.GREEN_BRIGHT);

                    // Refresh the screen
                    refreshWithHandler();
                }
            });

            // Put the cursor in the usable input area
            screen.setCursorPosition(cursorStartPosition);

            drawBorders();

            startInputListener(screen, key ->
            {
                // LETTER KEY
                if (key.getKeyType() == KeyType.Character) {
                    // Add this key to the input buffer at cursorIndex
                    currentInputLine.insert(cursorIndex, key.getCharacter());
                    ++cursorIndex;
                    drawInputString(currentInputLine.toString());

                    if (!isAwaitingResponse) {
                        clearStatusBarArea();
                        refreshWithHandler();
                    }
                }

                // ENTER KEY
                else if (key.getKeyType() == KeyType.Enter) {
                    // Check if the user wants a new line, or a
                    // prompt submission
                    if (key.isShiftDown()) {
                        // Insert a newline
                        addToInputBuffer('\n');
                    } else {
                        // Don't submit the inputString if we're waiting for a response or
                        // if the inputString is empty or blank.
                        if (!isAwaitingResponse && !currentInputLine.toString().isBlank()) {
                            // Mark that we are going to be waiting for a response
                            isAwaitingResponse = true;
                            // Clear our input area
                            clearInputArea();

                            screen.setCursorPosition(cursorStartPosition);

                            // Add our prompt to the input buffer
                            inputBuffer.add(currentInputLine.toString());

                            // Display the prompt in the output area
                            drawOutputString(new ResponseObject(
                                    "[" + BABY_BLUE + "You" + RESET + "]: " + currentInputLine.toString(),
                                    GeminiInterface.currentTime.instant()
                            ));

                            // Clear currentInputLine
                            currentInputLine.setLength(0);
                            cursorIndex = 0;
                            drawInputString("");

                            // Make sure we really did get our history string
                            if (!fullHistory.isEmpty()) {
                                // Start our query thread using a lambda
                                new Thread(() -> {
                                    try {
                                        // Attempt to get a reply from Gemini
                                        String reply = geminiInterface.sendPrompt(fullHistory.toString());

                                        // And draw it to the output area
                                        drawOutputString(new ResponseObject(
                                                reply,
                                                GeminiInterface.currentTime.instant()
                                        ));

                                    } catch (final com.google.genai.errors.ServerException e) {
                                        drawStatusBarString("Server is taking longer than usual... Send your prompt again.");
                                        redrawStatusBarString(TextColor.ANSI.RED_BRIGHT);
                                        System.err.println("["
                                                + getFormattedTime(GeminiInterface.currentTime.instant())
                                                + GeminiInterface.RED + "  Error" + GeminiInterface.RESET
                                                + "]: The server is taking longer than usual... Retrying."
                                        );
                                    } catch (final com.google.genai.errors.ApiException e) {
                                        drawStatusBarString("You may have exceeded your quota. Check your usage. ");
                                        redrawStatusBarString(TextColor.ANSI.RED_BRIGHT);
                                        System.err.println("["
                                                + getFormattedTime(GeminiInterface.currentTime.instant())
                                                + GeminiInterface.RED + "  Error" + GeminiInterface.RESET
                                                + "]: You may have exceeded your quota. Check the exception message below."
                                        );

                                        System.err.println(e.getMessage());
                                        System.err.println(Arrays.toString(e.getStackTrace()));
                                    } catch (final Exception e) {
                                        drawStatusBarString("Unknown exception occurred while attempting to retrieve your response!");
                                        redrawStatusBarString(TextColor.ANSI.RED_BRIGHT);
                                        System.err.println("["
                                                + getFormattedTime(GeminiInterface.currentTime.instant())
                                                + GeminiInterface.RED + "  Error" + GeminiInterface.RESET
                                                + "]: Caught an unlabeled exception while attempting to retrieve response from Gemini."
                                        );

                                        System.err.println(e.getMessage());
                                        System.err.println(Arrays.toString(e.getStackTrace()));
                                    } finally {
                                        isAwaitingResponse = false;
                                    }
                                }).start();

                                // While Gemini is thinking, display our prompt prepended with the spinner
                                while (isAwaitingResponse) {
                                    // Enter loop that prints the circle drawing chars
                                    for (char c : spinnerFrames)
                                    {
                                        // Prevent the spinner from interrupting screen resizing stuff
                                        synchronized (lockObject) {
                                            drawStatusBarString(String.valueOf(c) + " Gemini is thinking...  ");
                                            redrawStatusBarString(TextColor.ANSI.YELLOW_BRIGHT);
                                        }
                                        safeSleep(100); // 100ms seems to be the sweet spot
                                    }
                                }

                                // Prepare the status bar area for a new reply prompt
                                clearStatusBarArea();
                                refreshWithHandler();

                                // Draw the new reply prompt (This prompt will go away once
                                // the user types, and we're not currently waiting for a reply)
                                drawStatusBarString("New reply available");
                                redrawStatusBarString(TextColor.ANSI.GREEN_BRIGHT);
                            }
                        }
                    }
                }

                // BACKSPACE KEY
                else if (key.getKeyType() == KeyType.Backspace) {
                    // Make sure the user isn't trying to backspace on an empty currentInputLine buffer.
                    if (cursorIndex > 0) {
                        currentInputLine.deleteCharAt(cursorIndex - 1);
                        --cursorIndex;
                        drawInputString(currentInputLine.toString());
                    }
                }

                // TAB KEY
                else if (key.getKeyType() == KeyType.Tab) {
                    // Insert 4 spaces if tab is pressed
                    currentInputLine.append("    ");
                    drawInputString(currentInputLine.toString());
                }

                // --------------------------------------------------
                // INPUT AREA NAVIGATION CONTROL
                // --------------------------------------------------
                else if (key.getKeyType() == KeyType.ArrowUp) {
                    // Is the user trying to scroll the output window up?
                    if (key.isCtrlDown()) {
                        scrollOffset++;
                        redrawOutputBuffer();
                    }
                }
                else if (key.getKeyType() == KeyType.ArrowDown) {
                    // Is the user trying to scroll the output window down?
                    if (key.isCtrlDown()) {
                        if (scrollOffset > 0) {
                            scrollOffset--;
                            redrawOutputBuffer();
                        }
                    }
                }
                else if (key.getKeyType() == KeyType.ArrowLeft) {
                    if (cursorIndex > 0) {
                        --cursorIndex;
                    }

                    // Update our cursor position based on the new cursorIndex,
                    // and refresh the screen
                    updateCursorPosition();
                    refreshWithHandler();
                }
                else if (key.getKeyType() == KeyType.ArrowRight) {
                    // Make sure we're not at the end of the input string
                    // before moving the cursor index
                    if (cursorIndex < currentInputLine.length()) {
                        ++cursorIndex;
                    }

                    // Update our cursor position based on the new cursorIndex,
                    // and refresh the screen
                    updateCursorPosition();
                    refreshWithHandler();
                }
            });
        } catch (final IOException e) {
            // Indicate IO exception occurred when trying to create the terminal screen
            System.err.println("[" + getFormattedTime(GeminiInterface.currentTime.instant()) + GeminiInterface.RED + "  Error" + GeminiInterface.RESET + "]: "
                    + "Exception encountered while trying to create the terminal screen - " + GeminiInterface.RED + "FATAL" + GeminiInterface.RESET);
            System.err.println(e.getMessage());
        }
    }

    // Used to recalculate sizes of various "areas" on resizing, etc.
    private void recalculateLayout() {
        TerminalSize size = screen.getTerminalSize();
        int maxColumns = size.getColumns();
        int maxRows = size.getRows();
        graphics = screen.newTextGraphics();

        // Set up output text area
        outputAreaStartLocation = new TerminalPosition(1, 1);
        outputAreaSize = new TerminalSize(Math.max(1, maxColumns - 2), Math.max(1, maxRows - 12));
        outputArea = graphics.newTextGraphics(outputAreaStartLocation, outputAreaSize);

        // Set up input text area
        inputAreaStartLocation = new TerminalPosition(1, Math.max(1, maxRows - 8));
        inputAreaSize = new TerminalSize(Math.max(1, maxColumns - 2), 7);
        inputArea = graphics.newTextGraphics(inputAreaStartLocation, inputAreaSize);

        // Set up status bar area
        statusBarAreaStartLocation = new TerminalPosition(1, maxRows - 10);
        statusBarAreaSize = new TerminalSize(Math.max(1, maxColumns- 2), 1);
        statusBarArea = graphics.newTextGraphics(statusBarAreaStartLocation, statusBarAreaSize);

        // Set our cursor starting position
        cursorStartPosition = new TerminalPosition(inputAreaStartLocation.getColumn() + 11, inputAreaStartLocation.getRow());
    }

    // Close the terminal screen
    public void exitScreen() {
        try {
            screen.close();
        } catch (final java.io.IOException e) {
            System.err.println("[" + getFormattedTime(GeminiInterface.currentTime.instant()) + GeminiInterface.RED + "  Error" + GeminiInterface.RESET + "]: "
                    + "Exception encountered while trying to close the terminal screen - " + GeminiInterface.RED + "FATAL" + GeminiInterface.RESET);
            System.err.println(e.getMessage());
        }
    }

    // Format an Instant object to read as HH:MM:SS
    // Set correct timezone on formatted string
    static public String getFormattedTime(Instant instant) {
        // Get a DateTimeFormatter to format the Instant passed to us
        DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
        return TIME_FMT.format(instant);
    }

    // Wrap an inputted string in a smart manner, rather than chopping
    // strings in half blindly. This was implemented due to my original line
    // wrap functionality blindly slicing strings at the column boundary.
    // When it did this, sometimes it would split an ANSI control code
    // in half, and would cause the program to crash.
    private List<String> smartWordWrap(String text, int maxWidth) {
        List<String> splitLines = new ArrayList<>();

        // Empty string passed?
        if (text.isEmpty()) {
            splitLines.add("");
            return splitLines;
        }

        StringBuilder currentLine = new StringBuilder();

        for (String word : text.split(" ")) {
            // Have we reached the boundary?
            if (currentLine.length() + word.length() + 1 > maxWidth) {
                splitLines.add(currentLine.toString());
                currentLine.setLength(0);
            }

            // Only add a space if there's already a word on this line
            if (!currentLine.isEmpty()) {
                currentLine.append(" ");
            }

            // Append the word to currentLine
            currentLine.append(word);
        }

        // Add the remaining line
        if (!currentLine.isEmpty()) {
            splitLines.add(currentLine.toString());
        }

        return splitLines;
    }

    // (Re)draw the output buffer to the screen
    public void redrawOutputBuffer() {
        clearOutputArea();

        int maxRows = outputAreaSize.getRows();
        int maxColumn = outputArea.getSize().getColumns() - 12;
        int currentLine = maxRows - 1 + scrollOffset;

        // Traverse our outputBuffer in reverse (we want to print the newest
        // ResponseObject first since we're printing from the bottom of the
        // output area upwards).
        outer:
        for (ResponseObject responseObject : outputBuffer.reversed()) {
            if (currentLine >= 0 && currentLine < maxRows) {
                // Print timestamp in the left gutter
                outputArea.putCSIStyledString(
                        1,
                        currentLine,
                        BABY_BLUE + getFormattedTime(responseObject.getTimeReceived()) + RESET
                );
            }

            // Traverse the current responseObject's lines list
            for (String string : responseObject.getResponseStringLines().reversed()) {
                // Have we scrolled completely past the top of the visible screen?
                if (currentLine < 0) {
                    break outer;
                }

                // Perform a smart word wrap on our inputted string
                List<String> wrappedLines = smartWordWrap(string, maxColumn);
                int totalRows = wrappedLines.size();

                // Start at the top row of this message block
                int topRow = currentLine - (totalRows - 1);

                for (int x = 0; x < totalRows; x++) {
                    int currentRow = topRow + x;

                    if (currentRow >= 0 && currentRow < maxRows) {
                        outputArea.putCSIStyledString(10, currentRow, ALT_VERTICAL_CHAR + " " + wrappedLines.get(x));
                    }
                }

                // Move up for the next string
                currentLine -= totalRows;
            }

            // Print our gutter bar as long as we're within the visible window
            if (currentLine >= 0 && currentLine < maxRows) {
                outputArea.putCSIStyledString(10, currentLine, String.valueOf(ALT_VERTICAL_CHAR));
            }

            // Add a newline between the ResponseObjects
            currentLine--;
        }

        // Redraw the borders and refresh the screen
        drawBorders();
        refreshWithHandler();
    }

    // Thread to handle user input (prompts)
    public void startInputListener(Screen screen, Consumer<KeyStroke> onKeyPressed) {
        Thread inputThread = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    KeyStroke key = screen.readInput();
                    if (key == null || key.getKeyType() == KeyType.EOF) {
                        break;
                    }
                    onKeyPressed.accept(key);
                }
            } catch (final IOException e) {
                // This needs to be replaced with our standard exception
                // reporting method. Is only temporary right now (sorry if I forgot! ~NJG)
                e.printStackTrace();

                // Exit with a -3 errno
                System.exit(-3);
            }
        });

        // Make sure this thread is killed when the program exits
        inputThread.setDaemon(true);
        inputThread.start();
    }

    // Public helper methods
    public void drawOutputString(final ResponseObject response) {
        scrollOffset = 0;
        // PART OF THE MEMORY BUFFER SYSTEM
        // Note: Had some trouble getting this to work, but I finally
        //      have a system that works well for both me (the user) and Gemini.
        //
        // It looks a little bit tacky code-wise, but I've been struggling with this UI
        // for the past few days, and I'm getting so tired of dealing with Lanterna lol!
        // I'm ready for the weekend haha. ~NJG
        if (response.getResponseString().contains("[" + BABY_BLUE + "You" + RESET + "]:")) {
            fullHistory.append("[User]: ");
            fullHistory.append(response.getResponseString().substring(22));

            outputBuffer.add(response);
        }
        else {
            fullHistory.append("[Response]: ");
            fullHistory.append(response.getResponseString());
            outputBuffer.add(new ResponseObject(
                    "[" + GREEN_BRIGHT + "Gemini" + RESET + "]: " + response.getResponseString(),
                    response.getTimeReceived()
            ));
        }

        // Prevent the redraw from messing with the spinner and/or the gemini response
        synchronized (lockObject) {
            // draw the output buffer to the output area
            redrawOutputBuffer();
        }
    }

    private void updateCursorPosition() {
        // Set our max column lengths (first line has a diff max
        // column size due to the [Prompt]: prefix.)
        int firstLineMaxColumn = inputAreaSize.getColumns() - 12;
        int otherLinesMaxColumn = inputAreaSize.getColumns() - 2;
        int targetColumn, targetRow;

        if (cursorIndex <= firstLineMaxColumn) {
            // Cursor is on the first line
            targetRow = inputAreaStartLocation.getRow();
            targetColumn = inputAreaStartLocation.getColumn() + 11 + cursorIndex;
        }
        else {
            // Cursor is not on the first line
            int remaining = cursorIndex - firstLineMaxColumn;
            int rowOffset = 1 + (remaining / otherLinesMaxColumn);
            int colOffset = 1 + (remaining % otherLinesMaxColumn);

            // calculate where the cursor should be based on cursorIndex's value
            targetRow = inputAreaStartLocation.getRow() + rowOffset;
            targetColumn = inputAreaStartLocation.getColumn() + colOffset;
        }

        // Set the new cursor position with our calculated value
        screen.setCursorPosition(new TerminalPosition(targetColumn, targetRow));
    }

    // Print a string to the input area
    public void drawInputString(final String string) {
        // Clear the input area
        clearInputArea();

        // Make sure the foreground color is set
        inputArea.setForegroundColor(TextColor.ANSI.WHITE_BRIGHT);

        // Split our input string into lines
        String[] lines = string.split("\\R", -1);

        // Prepare for line wrapping
        int maxRows = inputAreaSize.getRows();
        int startLine = Math.max(0, lines.length - maxRows);
        int lastPrintedRow = 0;

        // Used to properly align the cursor
        String lastPrintedText = "";

        // Walk through all the lines of the string to print
        // (If the string to print has more lines than we have space,
        //  default to using maxRows instead to prevent possible overdraw)
        for (int i = 0; i < Math.min(lines.length, maxRows); i++) {
            String line = lines[startLine + i];

            // Do we need to split the string so we can print on the next row?
            while (line.length() >= inputAreaSize.getColumns() - (i == 0 ? 11 : 2) && i < maxRows - 1) {
                if (i == 0) {
                    // If we're on the first line, make sure to print the prompt prefix prior to printing the rest
                    inputArea.putCSIStyledString(1, 0, "[" + GREEN + "Prompt" + RESET + "]: " + line.substring(0, inputAreaSize.getColumns() - 12));
                    line = line.substring(inputAreaSize.getColumns() - 12);
                } else {
                    inputArea.putString(1, i, line.substring(0, inputAreaSize.getColumns() - 2));
                    line = line.substring(inputAreaSize.getColumns() - 2);
                }

                i++;
            }

            // Are we on the first line (that should have the prefix?)
            if (i == 0) {
                inputArea.putCSIStyledString(1, 0, "[" + GREEN_BRIGHT + "Prompt" + RESET + "]: " + line);
                lastPrintedText = line;
            } else {
                inputArea.putString(1, i, line);
                lastPrintedRow = i;
                lastPrintedText = line;
            }

            // Update the cursor position based on the new cursorIndex value
            updateCursorPosition();
        }

        // Send in the changes
        refreshWithHandler();
    }

    // Add a character to the input area current line buffer
    private void addToInputBuffer(final char c) {
        currentInputLine.append(c);
        drawInputString(currentInputLine.toString());
    }

    private void redrawStatusBarString(TextColor color) {
        clearStatusBarArea();

        statusBarArea.setForegroundColor(color);
        statusBarArea.putCSIStyledString(1, 0, statusBarBuffer.toString());
        refreshWithHandler();
    }

    // Draw a string to the status bar area
    // Note: status bar printing is not accumulative - it will only print provided string
    private void drawStatusBarString(String string)
    {
        // Add the string to the status bar buffer
        statusBarBuffer.setLength(0);
        statusBarBuffer.append(string);
    }

    // Clear the output area screen by filling it with blanks
    private void clearOutputArea() {
        // Fill our output area with empty's
        outputArea.fill(' ');
    }
    // Clear the input area screen by filling it with blanks
    private void clearInputArea() {
        inputArea.fill(' ');
    }
    // Clear the status bar area by filling it with blanks
    private void clearStatusBarArea() {
        statusBarArea.fill(' ');
    }

    // screen.refresh() call, with an exception handler
    private void refreshWithHandler() {
        try {
            screen.refresh();
        } catch (final java.io.IOException e) {
            System.err.println("[" + GeminiInterface.currentTime.instant() + GeminiInterface.RED + "  Error" + GeminiInterface.RESET + "]: "
                    + "Exception encountered while trying to make changes to the terminal screen - " + GeminiInterface.GREEN + "NON-FATAL" + GeminiInterface.RESET);
            System.err.println(e.getMessage());
        }
    }
    // Thread.sleep(length) call, with an exception handler.
    private void safeSleep(int length) {
        try {
            Thread.sleep(length);
        } catch (final InterruptedException e) {
            System.err.println("["
                    + getFormattedTime(GeminiInterface.currentTime.instant()) + GeminiInterface.RED + "  ERROR" + GeminiInterface.RESET
                    + "]: Sleeping thread interrupted -- A thread did not get to sleep the full " + length + " ms");
        }
    }

    // Corner characters have been left hard-coded to their single-line
    // variants because it looks really cool and structural-art like
    //
    // Draw the output area and input area borders
    private void drawBorders() {

        /* ***************************************
        UPPER RECTANGLE
        *************************************** */

        // Set the border colors
        graphics.setForegroundColor(TextColor.ANSI.YELLOW);
        // Draw the horizontal lines of the upper rectangle
        graphics.drawLine(1, 0, screen.getTerminalSize().getColumns() - 1, 0, HORIZONTAL_CHAR);
        graphics.drawLine(1, screen.getTerminalSize().getRows() - 11, screen.getTerminalSize().getColumns() - 2, screen.getTerminalSize().getRows() - 11, HORIZONTAL_CHAR);
        // Draw the vertical lines of the upper rectangle
        graphics.drawLine(0, 1, 0, screen.getTerminalSize().getRows() - 12, VERTICAL_CHAR);
        graphics.drawLine(screen.getTerminalSize().getColumns() - 1, 1, screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 12, VERTICAL_CHAR);
        // Draw corners of the upper rectangle
        graphics.setCharacter(0, 0, '┌');
        graphics.setCharacter(screen.getTerminalSize().getColumns() - 1, 0, '┐');
        graphics.setCharacter(0, screen.getTerminalSize().getRows() - 11, '└');
        graphics.setCharacter(screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 11, '┘');

        /* ***************************************
        LOWER RECTANGLE
        *************************************** */

        // Draw the horizontal lines of the lower rectangle
        graphics.drawLine(1, screen.getTerminalSize().getRows() - 9, screen.getTerminalSize().getColumns() - 2, screen.getTerminalSize().getRows() - 9, HORIZONTAL_CHAR);
        graphics.drawLine(1, screen.getTerminalSize().getRows() - 1, screen.getTerminalSize().getColumns() - 2, screen.getTerminalSize().getRows() - 1, HORIZONTAL_CHAR);
        // Draw the vertical lines of the lower rectangle
        graphics.drawLine(0, screen.getTerminalSize().getRows() - 8, 0, screen.getTerminalSize().getRows() - 2, VERTICAL_CHAR);
        graphics.drawLine(screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 8, screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 2, VERTICAL_CHAR);
        // Draw corners of lower rectangle
        graphics.setCharacter(0, screen.getTerminalSize().getRows() - 9, '┌');
        graphics.setCharacter(screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 9, '┐');
        graphics.setCharacter(0, screen.getTerminalSize().getRows() - 1, '└');
        graphics.setCharacter(screen.getTerminalSize().getColumns() - 1, screen.getTerminalSize().getRows() - 1, '┘');
    }
}


