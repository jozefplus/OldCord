package com.s1cord;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import org.json.JSONObject;

/** Edit my profile (Display Name, Pronouns, Bio, Banner Color), presence status, and Sign Out. */
public class SettingsActivity extends Activity {
    private EditText globalName, pronouns, bio, accent, customStatus;
    private Spinner statusSpinner;
    private Button saveBtn;
    private static final String[] STATUS_VALUES = {"online", "idle", "dnd", "invisible"};
    private static final String[] STATUS_LABELS = {"Online", "Idle", "Do Not Disturb", "Invisible"};

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.settings);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        setTitle("Profile & Settings");

        globalName = (EditText) findViewById(R.id.globalname);
        pronouns = (EditText) findViewById(R.id.pronouns);
        bio = (EditText) findViewById(R.id.bio);
        accent = (EditText) findViewById(R.id.accent);
        customStatus = (EditText) findViewById(R.id.customstatus);
        statusSpinner = (Spinner) findViewById(R.id.statusspinner);
        saveBtn = (Button) findViewById(R.id.savebtn);

        ArrayAdapter<String> ad = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, STATUS_LABELS);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        statusSpinner.setAdapter(ad);

        saveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                save();
            }
        });

        findViewById(R.id.logoutbtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                App.inst.prefs().edit().remove("token").commit();
                Api.token = null;
                Intent i = new Intent(SettingsActivity.this, LoginActivity.class);
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(i);
                finish();
            }
        });

        loadCurrent();
    }

    private void loadCurrent() {
        Bg.go(new Bg.Job<JSONObject>() {
            public JSONObject run() throws Exception {
                return Api.userProfile(Api.myUserId != null ? Api.myUserId : "@me", null);
            }
        }, new Bg.Done<JSONObject>() {
            public void ok(JSONObject p) {
                if (isFinishing()) return;
                JSONObject u = p.optJSONObject("user");
                JSONObject up = p.optJSONObject("user_profile");
                if (u != null) {
                    String gn = u.optString("global_name", "");
                    if (!gn.equals("null")) globalName.setText(gn);
                    if (!u.isNull("accent_color")) {
                        accent.setText(String.format("#%06X", u.optInt("accent_color") & 0xFFFFFF));
                    }
                }
                if (up != null) {
                    String pr = up.optString("pronouns", "");
                    if (!pr.equals("null")) pronouns.setText(pr);
                    String b = up.optString("bio", "");
                    if (!b.equals("null")) bio.setText(b);
                }
            }

            public void fail(Exception e) {}
        });
    }

    private void save() {
        final String gn = globalName.getText().toString().trim();
        final String pr = pronouns.getText().toString().trim();
        final String b = bio.getText().toString().trim();
        final String ac = accent.getText().toString().trim();
        final String st = STATUS_VALUES[statusSpinner.getSelectedItemPosition()];
        final String cs = customStatus.getText().toString().trim();

        Integer colorVal = null;
        if (ac.length() > 0) {
            try {
                colorVal = Integer.valueOf(Color.parseColor(ac.startsWith("#") ? ac : "#" + ac) & 0xFFFFFF);
            } catch (Exception e) {
                Toast.makeText(this, "Invalid hex color", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        final Integer finalColor = colorVal;
        saveBtn.setEnabled(false);
        Bg.go(new Bg.Job<Object>() {
            public Object run() throws Exception {
                Api.updateProfile(gn, b, pr, finalColor);
                Api.updateStatus(st, cs);
                return null;
            }
        }, new Bg.Done<Object>() {
            public void ok(Object r) {
                saveBtn.setEnabled(true);
                Toast.makeText(SettingsActivity.this, "Profile saved", Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            }

            public void fail(Exception e) {
                saveBtn.setEnabled(true);
                Toast.makeText(SettingsActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
            }
        });
    }

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }
}
