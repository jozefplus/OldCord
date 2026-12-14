package com.s1cord;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONObject;

public class LoginActivity extends Activity {
    private EditText emailField, passField, mfaField, tokenField;
    private TextView status;
    private Button loginBtn, tokenBtn;
    private String mfaTicket;

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String t = getIntent().getStringExtra("token");
        if (t != null && t.length() > 0) {
            Api.token = t;
            App.inst.prefs().edit().putString("token", t).commit();
        }
        if (Api.token != null) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.login);
        emailField = (EditText) findViewById(R.id.email);
        passField = (EditText) findViewById(R.id.password);
        mfaField = (EditText) findViewById(R.id.mfa);
        tokenField = (EditText) findViewById(R.id.token);
        status = (TextView) findViewById(R.id.status);
        loginBtn = (Button) findViewById(R.id.loginbtn);
        tokenBtn = (Button) findViewById(R.id.signin);

        loginBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                signInPassword();
            }
        });
        tokenBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                signInToken();
            }
        });
    }

    private void setBusy(boolean busy) {
        loginBtn.setEnabled(!busy);
        tokenBtn.setEnabled(!busy);
    }

    private void finishLogin(String token) {
        Api.token = token;
        App.inst.prefs().edit().putString("token", token).commit();
        startActivity(new Intent(LoginActivity.this, MainActivity.class));
        finish();
    }

    private void signInPassword() {
        if (mfaTicket != null) {
            final String code = mfaField.getText().toString().trim();
            if (code.length() == 0) return;
            setBusy(true);
            status.setText("");
            Bg.go(new Bg.Job<JSONObject>() {
                public JSONObject run() throws Exception {
                    return Api.mfaTotp(mfaTicket, code);
                }
            }, new Bg.Done<JSONObject>() {
                public void ok(JSONObject r) {
                    setBusy(false);
                    String tok = r.optString("token", "");
                    if (tok.length() > 0) {
                        finishLogin(tok);
                    } else {
                        status.setText("Unexpected 2FA response");
                    }
                }

                public void fail(Exception e) {
                    setBusy(false);
                    status.setText(Api.describe(e));
                }
            });
            return;
        }

        final String email = emailField.getText().toString().trim();
        final String pass = passField.getText().toString();
        if (email.length() == 0 || pass.length() == 0) return;
        setBusy(true);
        status.setText("");
        Api.token = null;
        Bg.go(new Bg.Job<JSONObject>() {
            public JSONObject run() throws Exception {
                return Api.login(email, pass);
            }
        }, new Bg.Done<JSONObject>() {
            public void ok(JSONObject r) {
                setBusy(false);
                String tok = r.optString("token", "");
                if (tok.length() > 0 && !tok.equals("null")) {
                    finishLogin(tok);
                } else if (r.optBoolean("mfa", false)) {
                    mfaTicket = r.optString("ticket", "");
                    mfaField.setVisibility(View.VISIBLE);
                    mfaField.requestFocus();
                    loginBtn.setText("Verify 2FA code");
                    status.setText("Enter your 6-digit 2FA code above.");
                } else {
                    status.setText("Login failed");
                }
            }

            public void fail(Exception e) {
                setBusy(false);
                String msg = e.getMessage() != null ? e.getMessage() : "";
                if (msg.contains("captcha_key")) {
                    status.setText("Discord requested a captcha. Use token login below.");
                } else {
                    status.setText(Api.describe(e));
                }
            }
        });
    }

    private void signInToken() {
        final String t = tokenField.getText().toString().trim().replace("\"", "");
        if (t.length() == 0) return;
        setBusy(true);
        status.setText("");
        Api.token = t;
        Bg.go(new Bg.Job<String>() {
            public String run() throws Exception {
                return Api.me().optString("username");
            }
        }, new Bg.Done<String>() {
            public void ok(String name) {
                finishLogin(t);
            }

            public void fail(Exception e) {
                Api.token = null;
                setBusy(false);
                status.setText(Api.describe(e));
            }
        });
    }
}
