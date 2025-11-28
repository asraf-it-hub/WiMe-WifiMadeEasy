package com.example.wifi1;

import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

public class MainActivity extends AppCompatActivity {
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_USERNAME_LIST = "username_list";
    private static final String PREFS_NAME = "UserCredentials";
    private static final String TAG = "MainActivity";
    /* access modifiers changed from: private */
    public static String username;
    /* access modifiers changed from: private */
    public String password;
    /* access modifiers changed from: private */
    public List<String> usernameList = new ArrayList();
    /* access modifiers changed from: private */
    public WebView webView;

    /* access modifiers changed from: package-private */
    public void changeUsernameList() {
        char[] superscripts = {8304, 185, 178, 179, 8308, 8309, 8310, 8311, 8312, 8313};
        String id = this.usernameList.get(0);
        for (int k = 0; k <= this.usernameList.size(); k++) {
            if (k < this.usernameList.size()) {
                id = this.usernameList.get(k);
            }
            for (int i = 0; i < id.length(); i++) {
                char[] charid = id.toCharArray();
                if (Character.isDigit(charid[i])) {
                    charid[i] = superscripts[Character.getNumericValue(charid[i])];
                    if (!this.usernameList.contains(new String(charid))) {
                        this.usernameList.add(new String(charid));
                    }
                }
            }
        }
    }

    /* access modifiers changed from: protected */
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        this.webView = (WebView) findViewById(R.id.webview);
        this.webView.setWebViewClient(new WebViewClient());
        WebSettings webSettings = this.webView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setMixedContentMode(2);
        loadCredentials();
        if (this.usernameList.isEmpty() || this.password == null) {
            showCredentialsDialog();
        } else {
            loadWebViewWithCredentials();
        }
    }

    private void loadCredentials() {
        SharedPreferences sharedPreferences = getSharedPreferences(PREFS_NAME, 0);
        this.password = sharedPreferences.getString(KEY_PASSWORD, (String) null);
        try {
            JSONArray jsonArray = new JSONArray(sharedPreferences.getString(KEY_USERNAME_LIST, "[]"));
            for (int i = 0; i < jsonArray.length(); i++) {
                this.usernameList.add(jsonArray.getString(i));
            }
            if (!this.usernameList.isEmpty()) {
                username = this.usernameList.get(0);
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    /* access modifiers changed from: private */
    public void saveCredentials(String username2, String password2) {
        SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, 0).edit();
        editor.putString(KEY_PASSWORD, password2);
        if (!this.usernameList.contains(username2)) {
            this.usernameList.add(username2);
        }
        changeUsernameList();
        editor.putString(KEY_USERNAME_LIST, new JSONArray(this.usernameList).toString());
        editor.apply();
    }

    private void showCredentialsDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle((CharSequence) "Enter Credentials");
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(1);
        final EditText usernameInput = new EditText(this);
        usernameInput.setHint("Username");
        layout.addView(usernameInput);
        final EditText passwordInput = new EditText(this);
        passwordInput.setHint("Password");
        passwordInput.setInputType(129);
        layout.addView(passwordInput);
        builder.setView((View) layout);
        builder.setPositiveButton((CharSequence) "OK", (DialogInterface.OnClickListener) new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                String username = usernameInput.getText().toString();
                String unused = MainActivity.this.password = passwordInput.getText().toString();
                MainActivity.this.saveCredentials(username, MainActivity.this.password);
                MainActivity.this.loadWebViewWithCredentials();
            }
        });
        builder.setNegativeButton((CharSequence) "Cancel", (DialogInterface.OnClickListener) new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                dialog.cancel();
            }
        });
        builder.show();
    }

    /* access modifiers changed from: private */
    public void loadWebViewWithCredentials() {
        this.webView.loadUrl("http://172.18.10.10:1000/logout?");
        this.webView.setWebViewClient(new WebViewClient() {
            int i = 1;

            public void onPageFinished(WebView view, String url) {
                if (!MainActivity.this.usernameList.isEmpty()) {
                    Log.d(MainActivity.TAG, "Username" + MainActivity.username);
                    this.i++;
                    MainActivity.this.webView.evaluateJavascript("document.getElementById('ft_un').value = '" + ((String) MainActivity.this.usernameList.get(this.i)) + "';document.getElementById('ft_pd').value = '" + MainActivity.this.password + "';document.forms[0].submit();", (ValueCallback) null);
                }
            }
        });
    }

    private void createList() {
    }
}
