package geminiTerm;

import com.google.api.core.CurrentMillisClock;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentResponse;

import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public class GeminiInterface {
    private String ApiKey;
    private Client client;
    private GenerateContentResponse responseInterface;
    private String modelName;

    // A system clock for terminal message timestamps
    static public Clock currentTime = Clock.systemUTC();

    private long MAX_RETRY_COUNT;

    // Terminal error message colors
    public static final String GREEN = "\u001B[32m";
    public static final String RED = "\u001B[31m";
    public static final String RESET = "\u001B[0m";

    // Public signals (Messages)
    public boolean isAwaitingResponse;

    // Primary constructor
    public GeminiInterface() {
        // Set our model
        modelName = "gemini-3.8-flash";

        // Set our API key
        ApiKey = System.getenv("GEMINI_API_KEY");

        // Make sure our API key is good
        if (verifyApiKey()) {
            // Create our gemini client
            client = Client.builder()
                    .apiKey(getApiKey())
                    .build();

            System.out.println(
                    "[" + TerminalInterface.getFormattedTime(currentTime.instant()) + GREEN + "  SUCCESS" + RESET + "]:"
                            + " Connected to the Gemini API Interface"
            );

            // Set our max retry count attribute
            // (10 retries by default)
            setMaxRetryCount(10);

            // We aren't waiting for a response yet
            isAwaitingResponse = false;
        }
        // Invalid API key, do not set up the gemini interface
    }

    // Public interface methods
    public String promptGemini(String prompt) {
        long retryCount = 0;
        while (true) {
            try {
                // Query Gemini for a response using provided prompt
                responseInterface = client.models.generateContent(
                        modelName,
                        prompt,
                        null
                );

                // Return Gemini's response as a String
                return responseInterface.text();
            } catch (final com.google.genai.errors.ServerException e) {

                if (retryCount == getMaxRetryCount()) {

                    // Maximum retry count has been reached
                    // Print an error message indicating so and break
                    // the retry loop
                    System.err.println(
                            "[" + TerminalInterface.getFormattedTime(currentTime.instant()) + RED + " ERROR" + RESET + "]: "
                                    + "  Reached maximum number of retries - Preventing further attempts..."
                    );

                    // Return an empty string (indicates error)
                    return "";
                }

                // Increment our retry count
                ++retryCount;

                // Display an error message indicating number of tries and time stamped with system time
                System.err.println(
                        "[" + TerminalInterface.getFormattedTime(currentTime.instant()) + RED + "  ERROR" + RESET + "]: "
                                + "  Server taking longer than expected. Retrying query (Retry " + retryCount + ")"
                );
            }
            catch (final com.google.genai.errors.GenAiIOException e)
            {
                System.err.println(
                        "[" + TerminalInterface.getFormattedTime(currentTime.instant())
                        + RED + "  Error" + RESET + "]: Error getting a response from Gemini"
                );
            }
        }
    }

    // Public prompt submission thread
    public String sendPrompt(String prompt) throws Exception {

        // Query Gemini for a response using input from prompt
        responseInterface = client.models.generateContent(
                modelName,
                prompt,
                null
        );

        // Return Gemini's response
        return responseInterface.text();
    }

    public String getModelName() {
        return modelName;
    }

    public void closeGeminiInterface() {
        // Close our client connection
        client.close();
    }

    // Private helpers
    private boolean verifyApiKey() {
        if (getApiKey() == null || getApiKey().isEmpty()) {
            System.err.println("[" + currentTime.withZone(ZoneId.systemDefault()).instant() + RED + "  ERROR" + RESET + "]:"
                    + "Error: GEMINI_API_KEY environment variable is not set."
            );

            System.err.println("     : Set a new API key using [YourInstance].setApiKey(String NEW_KEY)");
            System.err.println("     : and call this constructor again. ");

            return false;
        }

        return true;
    }

    // Getters
    public String getApiKey() {
        return ApiKey;
    }

    public long getMaxRetryCount() {
        return MAX_RETRY_COUNT;
    }

    // Setters
    public void setApiKey(String APIKEY) {
        ApiKey = APIKEY;
    }

    public void setMaxRetryCount(long count) {
        MAX_RETRY_COUNT = count;
    }
}

