package com.wifi.autologin;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.*;
import android.webkit.SslErrorHandler;
import android.net.http.SslError;
import androidx.appcompat.app.AppCompatActivity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.EditText;
import android.widget.LinearLayout;

public class MainActivity extends AppCompatActivity implements NetworkMonitor.NetworkStateListener {
    private WebView webView;
    private CredentialManager credentialManager;
    private NetworkMonitor networkMonitor;
    private static final String OLD_URL = "https://hfw.vitap.ac.in:8090/httpclient.html";
    private static final String NEW_URL = "http://172.18.10.10:1000/login?";
    private boolean isAutoLoginAttempted = false;
    private String currentUrl = OLD_URL; // Start with the old URL
    private boolean tryingNewUrl = false; // Track if we're trying the new URL as fallback
    private long lastLoginAttemptTime = 0; // Track when the last login attempt was made
    private int loginAttemptCounter = 0; // Track login attempts with different username prefixes
    private String originalUsername = ""; // Store the original username
    private String[] superscriptNumbers = {"⁰", "¹", "²", "³", "⁴", "⁵", "⁶", "⁷", "⁸", "⁹"}; // Superscript numbers for username modification
    private boolean jsInitiatedRetry = false; // Track if JavaScript has initiated a retry to avoid duplicate attempts

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        credentialManager = new CredentialManager(this);
        networkMonitor = new NetworkMonitor(this);
        networkMonitor.setNetworkStateListener(this);

        setupWebView();
        networkMonitor.startMonitoring();
        
        // Initial load
        loadLoginPage();
    }

    private void setupWebView() {
        WebSettings webSettings = webView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(true);

        // Add JavaScript interface for immediate retry when overlimits are detected
        webView.addJavascriptInterface(new JavaScriptInterface(), "androidInterface");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                Log.d("WebView", "Page finished loading: " + url);
                // Only reset the auto login attempt flag if we're not in the middle of an auto-login process
                // This prevents resetting the flag when the page loads after submitting credentials
                if (!isAutoLoginAttempted || url.contains("login")) {
                    // Reset the auto login attempt flag when a new page is loaded (but only for login pages)
                    isAutoLoginAttempted = false;
                }
                handlePageLoad();
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                // Check for overlimits after page is visible
                checkForOverlimits();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                Log.e("WebView", "Error loading page: " + error.getDescription() + " for URL: " + request.getUrl());
                
                // Check if this is a network error that indicates the portal is not accessible
                String errorDescription = error.getDescription().toString().toLowerCase();
                
                // Don't switch portals immediately after a login attempt to avoid switching on post-authentication errors
                long timeSinceLoginAttempt = System.currentTimeMillis() - lastLoginAttemptTime;
                boolean isTooSoonToSwitch = timeSinceLoginAttempt < 1000; // 10 seconds threshold
                
                if (isAutoLoginAttempted && !isTooSoonToSwitch && (errorDescription.contains("net::err_name_not_resolved") || 
                    errorDescription.contains("webpage not available") ||
                    errorDescription.contains("net::err_connection_timed_out") ||
                    errorDescription.contains("net::err_network_changed") ||
                    errorDescription.contains("net::err_internet_disconnected"))) {
                    
                    Log.d("MainActivity", "Network error detected after login attempt (not too soon), switching to other portal");
                    // Switch to the other portal immediately
                    switchToOtherPortal();
                } else if (!isAutoLoginAttempted && (errorDescription.contains("net::err_name_not_resolved") ||
                           errorDescription.contains("net::err_connection_timed_out") ||
                           errorDescription.contains("net::err_network_changed") ||
                           errorDescription.contains("net::err_internet_disconnected"))) {
                    // If we haven't tried to login yet and get a network error, this means the portal is not accessible
                    Log.d("MainActivity", "Network error detected before login, switching to other portal");
                    switchToOtherPortal();
                } else if (isAutoLoginAttempted && isTooSoonToSwitch) {
                    Log.d("MainActivity", "Error detected too soon after login attempt, not switching portals");
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                Log.e("WebView", "SSL error: " + error.toString());
                // Ignore SSL certificate errors for the college's self-signed certificates
                handler.proceed(); // This allows the connection despite SSL errors
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                Log.d("WebView", "Loading URL: " + url);
                return false; // Return false to let the WebView handle the URL normally
            }
        });
    }

    private void checkForOverlimits() {
        // Check if the current page contains indicators of login overlimits
        webView.evaluateJavascript(
            "(function() { return document.body.innerHTML.toLowerCase(); })();",
            new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String html) {
                    // Clean up the HTML string by removing escape characters
                    String cleanHtml = html.replaceAll("\\\\\"", "\"").replaceAll("^\"|\"$", "");
                    
                    // Check if page contains overlimit indicators
                    if (cleanHtml.contains("overlimit") || cleanHtml.contains("exceeded") || 
                        cleanHtml.contains("limit") || cleanHtml.contains("quota") || 
                        cleanHtml.contains("maximum") || cleanHtml.contains("simultaneous")) {
                        
                        Log.d("MainActivity", "Overlimit detected on page");
                        
                        // For the first portal, don't retry - just switch to the other portal if overlimit is detected
                        if (currentUrl.equals(OLD_URL)) {
                            Log.d("MainActivity", "Overlimit detected on first portal, switching to second portal");
                            switchToOtherPortal();
                        } else {
                            // For the second portal, continue with normal retry logic
                            Log.d("MainActivity", "Overlimit detected on second portal, trying next username");
                            
                            // Set the flag to indicate JavaScript has initiated a retry
                            jsInitiatedRetry = true;
                            
                            // Login failed due to overlimits, increment the attempt counter and try again with modified username
                            loginAttemptCounter++;
                            
                            // Log the appropriate username that will be tried
                            String nextUsername = getModifiedUsername(originalUsername, loginAttemptCounter);
                            Log.d("MainActivity", "Overlimit detected, trying with next username: " + nextUsername);
                            
                            // Try again with the same portal but modified username
                            isAutoLoginAttempted = false;
                            attemptAutoLogin(); // Try again with the incremented attempt counter
                        }
                    }
                }
            }
        );
    }

    // JavaScript interface to handle immediate retry requests from web page
    public class JavaScriptInterface {
        @android.webkit.JavascriptInterface
        public void tryNextUsername() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    // For the first portal, don't retry - just switch to the other portal if overlimit is detected
                    if (currentUrl.equals(OLD_URL)) {
                        Log.d("MainActivity", "Overlimit detected on first portal via JavaScript, switching to second portal");
                        switchToOtherPortal();
                    } else {
                        // For the second portal, continue with normal retry logic
                        // Set the flag to indicate JavaScript has initiated a retry
                        jsInitiatedRetry = true;
                        
                        // Login failed due to overlimits, increment the attempt counter and try again with modified username
                        loginAttemptCounter++;
                        
                        // Log the appropriate username that will be tried
                        String nextUsername = getModifiedUsername(originalUsername, loginAttemptCounter);
                        Log.d("MainActivity", "Overlimit detected on second portal via JavaScript, trying with next username: " + nextUsername);
                        
                        // Try again with the same portal but modified username
                        isAutoLoginAttempted = false;
                        attemptAutoLogin(); // Try again with the incremented attempt counter
                    }
                }
            });
        }
    }

    private void loadLoginPage() {
        webView.loadUrl(currentUrl);
    }

    private void handlePageLoad() {
        String[] credentials = credentialManager.getCredentials();
        String username = credentials[0];
        String password = credentials[1];

        if (!username.isEmpty() && !password.isEmpty() && !isAutoLoginAttempted) {
            // Try to auto-login with the current portal
            attemptAutoLogin();
        } else if (username.isEmpty() || password.isEmpty()) {
            // Show credentials input dialog
            showCredentialsDialog();
        }
    }

    private void attemptAutoLogin() {
        String[] credentials = credentialManager.getCredentials();
        String username = credentials[0];
        String password = credentials[1];

        if (!username.isEmpty() && !password.isEmpty()) {
            // Set the original username if not already set
            if (originalUsername.isEmpty()) {
                originalUsername = username;
            }
            
            // Set the login attempt time before attempting login
            lastLoginAttemptTime = System.currentTimeMillis();
            
            // Modify the username with superscript number based on attempt counter only for NEW_URL (second portal)
            String modifiedUsername;
            if (currentUrl.equals(NEW_URL)) {
                // Apply username modification for the second portal
                modifiedUsername = getModifiedUsername(username, loginAttemptCounter);
            } else {
                // Don't modify username for the first portal (OLD_URL)
                modifiedUsername = username;
            }
            
            // Auto-fill credentials with proper escaping to prevent XSS
            String escapedUsername = escapeJavaScriptString(modifiedUsername);
            String escapedPassword = escapeJavaScriptString(password);
            
            // Determine the login script based on the current URL
            String loginScript = "";
            if (currentUrl.equals(OLD_URL)) {
                // Old portal login script
                loginScript = "javascript:" +
                    "document.getElementById('username').value = '" + escapedUsername + "';" +
                    "document.getElementById('password').value = '" + escapedPassword + "';" +
                    "submitRequest();";
            } else if (currentUrl.equals(NEW_URL)) {
                // New portal login script - using specific selectors based on the actual HTML structure from the working MainActivity.java
                loginScript = "javascript:" +
                    "document.getElementById('ft_un').value = '" + escapedUsername + "';" +
                    "document.getElementById('ft_pd').value = '" + escapedPassword + "';" +
                    "document.forms[0].submit();";
            }
            
            webView.loadUrl(loginScript);
            isAutoLoginAttempted = true;
            
            // Set a timeout to check if login was successful and try the other portal if not
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (currentUrl.equals(OLD_URL)) {
                        // For the first portal, don't retry - just switch to the other portal if login fails
                        switchToOtherPortal();
                    } else {
                        // For the second portal, continue with normal retry logic
                        checkLoginSuccessAndFallback();
                    }
                }
            }, 1000); // Wait 1 second to see if login was successful
        }
    }

    private String getModifiedUsername(String originalUsername, int attemptCounter) {
        // Always use superscript from the initial login attempt (as per user request)
        // For attempt 0: superscript the first digit in the username
        // For attempt 1: superscript the second digit in the username
        // For attempt 2: superscript the third digit in the username, etc.
        StringBuilder modifiedUsername = new StringBuilder();
        int digitIndexToSuperscript = attemptCounter; // Which digit index to superscript (0-based)
        int currentDigitIndex = 0; // Track which digit we're currently processing
        
        for (char c : originalUsername.toCharArray()) {
            if (Character.isDigit(c)) {
                if (currentDigitIndex == digitIndexToSuperscript) {
                    // This is the digit we want to superscript based on the attempt counter
                    int digitValue = Character.getNumericValue(c);
                    modifiedUsername.append(superscriptNumbers[digitValue]); // Use the superscript version of the actual digit
                } else {
                    // Keep this digit as normal
                    modifiedUsername.append(c);
                }
                currentDigitIndex++; // Only increment when we encounter a digit
            } else {
                // If the character is not a digit, keep it as is
                modifiedUsername.append(c);
            }
        }
        return modifiedUsername.toString();
    }

    private void checkLoginSuccessAndFallback() {
        // Check if we're still on the login page by examining the page content
        webView.evaluateJavascript(
            "(function() { return document.body.innerHTML; })();",
            new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String html) {
                    // Check if the login was successful by looking for indicators of success or failure
                    // If still on login page, try the other portal or increment the attempt counter
                    if (isStillOnLoginPage(html)) {
                        // Only increment and retry if JavaScript hasn't already handled the retry
                        if (!jsInitiatedRetry) {
                            // Login failed, increment the attempt counter and try again with modified username
                            loginAttemptCounter++;
                            
                            // Log the appropriate username that will be tried based on the portal
                            String failedUsername, nextUsername;
                            if (currentUrl.equals(NEW_URL)) {
                                failedUsername = getModifiedUsername(originalUsername, loginAttemptCounter-1);
                                nextUsername = getModifiedUsername(originalUsername, loginAttemptCounter);
                                Log.d("MainActivity", "Login failed with username: " + failedUsername + ", trying with: " + nextUsername);
                            } else {
                                // For OLD_URL, use original username without modification
                                failedUsername = originalUsername;
                                nextUsername = originalUsername;
                                Log.d("MainActivity", "Login failed with username: " + failedUsername + ", trying again with same username (multiple login disabled for this portal)");
                            }
                            
                            // Try again with the same portal but modified username (or original username for OLD_URL)
                            isAutoLoginAttempted = false;
                            attemptAutoLogin(); // Try again with the incremented attempt counter
                        } else {
                            // JavaScript has already handled the retry, reset the flag
                            jsInitiatedRetry = false;
                        }
                    } else {
                        Log.d("MainActivity", "Login successful on current portal");
                        // Login successful - stop the process completely
                        loginAttemptCounter = 0;
                        jsInitiatedRetry = false; // Reset the flag after success
                        isAutoLoginAttempted = true; // Mark that we've successfully logged in
                    }
                }
            }
        );
    }

    private boolean isStillOnLoginPage(String html) {
        // Clean up the HTML string by removing escape characters
        String cleanHtml = html.replaceAll("\\\\\"", "\"").replaceAll("^\"|\"$", "");
        // Check if login form elements are still present in the page
        // For the old portal, we expect elements with 'username' and 'password' IDs
        // For the new portal, we check for common login form elements
        return cleanHtml.toLowerCase().contains("username") && 
               cleanHtml.toLowerCase().contains("password") &&
               (cleanHtml.toLowerCase().contains("login") || cleanHtml.toLowerCase().contains("sign") || cleanHtml.toLowerCase().contains("auth"));
    }

    private String escapeJavaScriptString(String input) {
        if (input == null) return "";
        return input.replace("\\", "\\\\")
                   .replace("'", "\\'")
                   .replace("\"", "\\\"")
                   .replace("\n", "\\n")
                   .replace("\r", "\\r")
                   .replace("\t", "\\t");
    }

    private void showCredentialsDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        
        final EditText usernameInput = new EditText(this);
        usernameInput.setHint("Username");
        final EditText passwordInput = new EditText(this);
        passwordInput.setHint("Password");
        passwordInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        
        layout.addView(usernameInput);
        layout.addView(passwordInput);
        
        new AlertDialog.Builder(this)
            .setTitle("Enter Credentials")
            .setView(layout)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    String username = usernameInput.getText().toString();
                    String password = passwordInput.getText().toString();
                    
                    if (!username.isEmpty() && !password.isEmpty()) {
                        credentialManager.saveCredentials(username, password);
                        
                        // Reset the portal selection and try login process with both portals
                        currentUrl = OLD_URL; // Start with the old portal
                        tryingNewUrl = false;
                        isAutoLoginAttempted = false;
                        loginAttemptCounter = 0; // Reset the login attempt counter
                        originalUsername = ""; // Reset the original username
                        loadLoginPage(); // Load the old portal first
                    }
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    @Override
    public void onNetworkChanged(boolean isConnected) {
        if (isConnected && networkMonitor.isOnCollegeWifi() && !isAutoLoginAttempted) {
            // Network is available and we're on college WiFi, try to load and auto-login
            // Only proceed if we haven't already successfully logged in
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    loadLoginPage();
                    isAutoLoginAttempted = false;
                    loginAttemptCounter = 0; // Reset the login attempt counter
                    originalUsername = ""; // Reset the original username
                }
            }, 2000); // Wait 2 seconds for network to stabilize
        }
    }

    @Override
    public void onWifiConnected(String ssid) {
        // WiFi connected, check if it's the college network and auto-login
        if (ssid != null && (ssid.contains("VIT-AP") || ssid.contains("vitap")) && !isAutoLoginAttempted) {
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    loadLoginPage();
                    isAutoLoginAttempted = false;
                    loginAttemptCounter = 0; // Reset the login attempt counter
                    originalUsername = ""; // Reset the original username
                }
            }, 2000);
        }
    }

    private void switchToOtherPortal() {
        // Switch to the other portal and try again
        if (currentUrl.equals(OLD_URL)) {
            Log.d("MainActivity", "Switching from old portal to new portal");
            currentUrl = NEW_URL;
            tryingNewUrl = true;
        } else {
            Log.d("MainActivity", "Switching from new portal to old portal");
            currentUrl = OLD_URL;
            tryingNewUrl = false;
        }
        isAutoLoginAttempted = false;
        loadLoginPage(); // Load the other portal
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Clean up network monitor if needed
    }
}
