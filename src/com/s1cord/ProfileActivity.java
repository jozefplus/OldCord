package com.s1cord;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Full Discord user profile screen in Holo dark style. */
public class ProfileActivity extends Activity {
    private String userId, guildId;
    private ImageView banner, avatar;
    private View progress, actions, badgesHdr, badgesDiv, connHdr, connDiv;
    private TextView displayName, userName, pronouns, badgesView, bioView, mutualsView;
    private LinearLayout connLayout;
    private Button dmBtn, friendBtn, blockBtn, editBtn;
    private int relType = 0; // 0=none, 1=friend, 2=blocked, 3=incoming, 4=outgoing

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.profile);
        getActionBar().setDisplayHomeAsUpEnabled(true);

        userId = getIntent().getStringExtra("user_id");
        guildId = getIntent().getStringExtra("guild_id");
        if (userId == null) userId = Api.myUserId;

        banner = (ImageView) findViewById(R.id.banner);
        avatar = (ImageView) findViewById(R.id.avatar);
        progress = findViewById(R.id.progress);
        actions = findViewById(R.id.actions);
        displayName = (TextView) findViewById(R.id.displayname);
        userName = (TextView) findViewById(R.id.username);
        pronouns = (TextView) findViewById(R.id.pronouns);
        badgesHdr = findViewById(R.id.badgeshdr);
        badgesDiv = findViewById(R.id.badgesdiv);
        badgesView = (TextView) findViewById(R.id.badges);
        bioView = (TextView) findViewById(R.id.bio);
        connHdr = findViewById(R.id.connhdr);
        connDiv = findViewById(R.id.conndiv);
        connLayout = (LinearLayout) findViewById(R.id.connections);
        mutualsView = (TextView) findViewById(R.id.mutuals);
        dmBtn = (Button) findViewById(R.id.dmbtn);
        friendBtn = (Button) findViewById(R.id.friendbtn);
        blockBtn = (Button) findViewById(R.id.blockbtn);
        editBtn = (Button) findViewById(R.id.editbtn);

        boolean isMe = userId != null && (userId.equals(Api.myUserId) || "@me".equals(userId));
        if (isMe) {
            actions.setVisibility(View.GONE);
            editBtn.setVisibility(View.VISIBLE);
            editBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    startActivityForResult(new Intent(ProfileActivity.this, SettingsActivity.class), 1);
                }
            });
        } else {
            setupActions();
        }

        load();
    }

    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 1 && res == RESULT_OK) load();
    }

    private void setupActions() {
        dmBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dmBtn.setEnabled(false);
                Bg.go(new Bg.Job<JSONObject>() {
                    public JSONObject run() throws Exception {
                        return Api.openDm(userId);
                    }
                }, new Bg.Done<JSONObject>() {
                    public void ok(JSONObject dm) {
                        dmBtn.setEnabled(true);
                        Intent res = new Intent();
                        res.putExtra("open_dm_id", dm.optString("id"));
                        res.putExtra("open_dm_name", displayName.getText().toString());
                        setResult(RESULT_OK, res);
                        finish();
                    }

                    public void fail(Exception e) {
                        dmBtn.setEnabled(true);
                        Toast.makeText(ProfileActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });

        friendBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                friendBtn.setEnabled(false);
                final boolean remove = (relType == 1 || relType == 4);
                Bg.go(new Bg.Job<Object>() {
                    public Object run() throws Exception {
                        if (remove) Api.removeRelationship(userId);
                        else Api.addFriend(userId);
                        return null;
                    }
                }, new Bg.Done<Object>() {
                    public void ok(Object r) {
                        friendBtn.setEnabled(true);
                        relType = remove ? 0 : (relType == 3 ? 1 : 4);
                        updateRelButtons();
                        Toast.makeText(ProfileActivity.this,
                                remove ? "Removed friend" : "Friend request updated",
                                Toast.LENGTH_SHORT).show();
                    }

                    public void fail(Exception e) {
                        friendBtn.setEnabled(true);
                        Toast.makeText(ProfileActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });

        blockBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                blockBtn.setEnabled(false);
                final boolean unblock = (relType == 2);
                Bg.go(new Bg.Job<Object>() {
                    public Object run() throws Exception {
                        if (unblock) Api.removeRelationship(userId);
                        else Api.blockUser(userId);
                        return null;
                    }
                }, new Bg.Done<Object>() {
                    public void ok(Object r) {
                        blockBtn.setEnabled(true);
                        relType = unblock ? 0 : 2;
                        updateRelButtons();
                        Toast.makeText(ProfileActivity.this,
                                unblock ? "Unblocked user" : "Blocked user",
                                Toast.LENGTH_SHORT).show();
                    }

                    public void fail(Exception e) {
                        blockBtn.setEnabled(true);
                        Toast.makeText(ProfileActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void updateRelButtons() {
        if (relType == 1) friendBtn.setText("Unfriend");
        else if (relType == 3) friendBtn.setText("Accept");
        else if (relType == 4) friendBtn.setText("Pending");
        else friendBtn.setText("Add Friend");

        blockBtn.setText(relType == 2 ? "Unblock" : "Block");
    }

    private void load() {
        progress.setVisibility(View.VISIBLE);
        Bg.go(new Bg.Job<Object[]>() {
            public Object[] run() throws Exception {
                JSONObject prof = Api.userProfile(userId, guildId);
                int rel = 0;
                if (!userId.equals(Api.myUserId) && !"@me".equals(userId)) {
                    try {
                        JSONArray rs = Api.relationships();
                        for (int i = 0; i < rs.length(); i++) {
                            JSONObject r = rs.getJSONObject(i);
                            if (userId.equals(r.optString("id"))) {
                                rel = r.optInt("type", 0);
                                break;
                            }
                        }
                    } catch (Exception ignored) {}
                }
                return new Object[]{prof, Integer.valueOf(rel)};
            }
        }, new Bg.Done<Object[]>() {
            public void ok(Object[] res) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                relType = ((Integer) res[1]).intValue();
                updateRelButtons();
                render((JSONObject) res[0]);
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                Toast.makeText(ProfileActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void render(JSONObject p) {
        JSONObject u = p.optJSONObject("user");
        if (u == null) return;
        JSONObject up = p.optJSONObject("user_profile");
        String uid = u.optString("id");

        String gn = u.optString("global_name", "");
        String un = u.optString("username", "");
        if (gn.length() == 0 || gn.equals("null")) gn = un;
        displayName.setText(gn);
        setTitle(gn);
        String disc = u.optString("discriminator", "0");
        userName.setText("0".equals(disc) ? "@" + un : un + "#" + disc);

        String pr = up != null ? up.optString("pronouns", "") : "";
        if (pr.length() > 0 && !pr.equals("null")) {
            pronouns.setText(pr);
            pronouns.setVisibility(View.VISIBLE);
        } else {
            pronouns.setVisibility(View.GONE);
        }

        // Banner image or color
        String bHash = u.optString("banner", "");
        if (bHash.length() == 0 || bHash.equals("null")) {
            if (up != null) bHash = up.optString("banner", "");
        }
        String bColor = u.optString("banner_color", "");
        if ((bColor.length() == 0 || bColor.equals("null")) && !u.isNull("accent_color")) {
            bColor = String.format("#%06x", u.optInt("accent_color") & 0xFFFFFF);
        }
        if (bColor.length() > 0 && !bColor.equals("null")) {
            try {
                banner.setBackgroundColor(Color.parseColor(bColor));
            } catch (Exception ignored) {}
        }
        if (bHash.length() > 0 && !bHash.equals("null")) {
            Img.load(banner, "https://cdn.discordapp.com/banners/" + uid + "/" + bHash + ".png?size=480", 480);
        }

        // Avatar
        String aHash = u.optString("avatar", "");
        String avUrl = (aHash.length() > 0 && !aHash.equals("null"))
                ? "https://cdn.discordapp.com/avatars/" + uid + "/" + aHash + ".png?size=128"
                : "https://cdn.discordapp.com/embed/avatars/" + ((Long.parseLong(uid) >> 22) % 6) + ".png";
        Img.load(avatar, avUrl, 128);

        // Bio
        String bio = up != null ? up.optString("bio", "") : u.optString("bio", "");
        if (bio.length() > 0 && !bio.equals("null")) {
            bioView.setText(bio);
        } else {
            bioView.setText("No bio set.");
        }

        // Badges / Achievements
        List<String> badgeNames = new ArrayList<String>();
        JSONArray bArr = p.optJSONArray("badges");
        if (bArr != null && bArr.length() > 0) {
            for (int i = 0; i < bArr.length(); i++) {
                JSONObject b = bArr.optJSONObject(i);
                if (b != null) {
                    String desc = b.optString("description", b.optString("id", ""));
                    if (desc.length() > 0) badgeNames.add("• " + desc);
                }
            }
        } else {
            int flags = u.optInt("public_flags", 0);
            if ((flags & (1 << 0)) != 0) badgeNames.add("• Discord Staff");
            if ((flags & (1 << 1)) != 0) badgeNames.add("• Partnered Server Owner");
            if ((flags & (1 << 2)) != 0) badgeNames.add("• HypeSquad Events");
            if ((flags & (1 << 3)) != 0) badgeNames.add("• Bug Hunter Level 1");
            if ((flags & (1 << 6)) != 0) badgeNames.add("• HypeSquad Bravery");
            if ((flags & (1 << 7)) != 0) badgeNames.add("• HypeSquad Brilliance");
            if ((flags & (1 << 8)) != 0) badgeNames.add("• HypeSquad Balance");
            if ((flags & (1 << 9)) != 0) badgeNames.add("• Early Supporter");
            if ((flags & (1 << 14)) != 0) badgeNames.add("• Bug Hunter Level 2");
            if ((flags & (1 << 17)) != 0) badgeNames.add("• Early Verified Bot Developer");
            if ((flags & (1 << 18)) != 0) badgeNames.add("• Moderator Programs Alumni");
            if ((flags & (1 << 22)) != 0) badgeNames.add("• Active Developer");
        }
        if (!badgeNames.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String bn : badgeNames) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(bn);
            }
            badgesView.setText(sb.toString());
            badgesHdr.setVisibility(View.VISIBLE);
            badgesDiv.setVisibility(View.VISIBLE);
            badgesView.setVisibility(View.VISIBLE);
        } else {
            badgesHdr.setVisibility(View.GONE);
            badgesDiv.setVisibility(View.GONE);
            badgesView.setVisibility(View.GONE);
        }

        // Connections
        connLayout.removeAllViews();
        JSONArray conns = p.optJSONArray("connected_accounts");
        if (conns != null && conns.length() > 0) {
            for (int i = 0; i < conns.length(); i++) {
                JSONObject c = conns.optJSONObject(i);
                if (c == null) continue;
                TextView tv = new TextView(this);
                String type = c.optString("type", "").toUpperCase();
                String cname = c.optString("name", "");
                boolean ver = c.optBoolean("verified", false);
                tv.setText(type + ": " + cname + (ver ? "  [Verified]" : ""));
                tv.setTextColor(0xFFDDDDDD);
                tv.setPadding(0, 4, 0, 4);
                connLayout.addView(tv);
            }
            connHdr.setVisibility(View.VISIBLE);
            connDiv.setVisibility(View.VISIBLE);
            connLayout.setVisibility(View.VISIBLE);
        } else {
            connHdr.setVisibility(View.GONE);
            connDiv.setVisibility(View.GONE);
            connLayout.setVisibility(View.GONE);
        }

        // Mutuals
        JSONArray mg = p.optJSONArray("mutual_guilds");
        int mf = p.optInt("mutual_friends_count", 0);
        if ((mg != null && mg.length() > 0) || mf > 0) {
            mutualsView.setText((mg != null ? mg.length() : 0) + " Mutual Servers • " + mf + " Mutual Friends");
            mutualsView.setVisibility(View.VISIBLE);
        } else {
            mutualsView.setVisibility(View.GONE);
        }
    }

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }
}
