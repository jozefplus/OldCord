package com.s1cord;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Holo-themed Discord client with an animated slide-out guild/channel sidebar. */
public class MainActivity extends Activity {
    static class Msg {
        String id, authorId, author, avatar, text, img, timeStr;
        long idNum, time;
        boolean showHead = true;
    }

    private View drawer, scrim, chatProgress, chanProgress, voiceBar;
    private TextView chatEmpty, voiceStatus;
    private Button muteBtn, deafBtn;
    private VoiceClient voice;
    private MenuItem callMenuItem;
    private boolean isDmChannel;
    private String currentChannelAvatar;
    private final Map<String, Item> dmInfo = new HashMap<String, Item>();
    private Ws listenWs;
    private java.util.Timer listenHb;
    private int listenSeq = -1;
    private android.app.AlertDialog incomingDialog;
    private android.media.Ringtone incomingRingtone;
    private String incomingChannelId;
    private static final int REQ_IMAGE = 101;
    private static final int REQ_PROFILE = 102;
    private ListView guildList, chanList, msgList;
    private EditText input;
    private Button earlier;

    private final List<Item> guilds = new ArrayList<Item>();
    private BaseAdapter guildAdapter;
    private ItemAdapter chanAdapter;
    private final List<Msg> msgs = new ArrayList<Msg>();
    private BaseAdapter msgAdapter;

    private String selectedGuildId = "@me";
    private String channelId;
    private boolean drawerOpen = true;
    private float drawerWidthPx;
    private float touchStartX, touchStartY;
    private boolean trackingEdge;

    private boolean resumed, polling, loadingOlder, sending;
    private final Runnable poller = new Runnable() {
        public void run() {
            poll();
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        getActionBar().setHomeButtonEnabled(true);

        drawer = findViewById(R.id.drawer);
        scrim = findViewById(R.id.scrim);
        chatProgress = findViewById(R.id.chatprogress);
        chanProgress = findViewById(R.id.chanprogress);
        chatEmpty = (TextView) findViewById(R.id.chatempty);
        voiceBar = findViewById(R.id.voicebar);
        voiceStatus = (TextView) findViewById(R.id.voicestatus);
        muteBtn = (Button) findViewById(R.id.mutebtn);
        deafBtn = (Button) findViewById(R.id.deafbtn);
        guildList = (ListView) findViewById(R.id.guildlist);
        chanList = (ListView) findViewById(R.id.chanlist);
        msgList = (ListView) findViewById(R.id.msglist);
        input = (EditText) findViewById(R.id.input);

        drawerWidthPx = 280 * getResources().getDisplayMetrics().density;

        scrim.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
            }
        });

        setupGuilds();
        setupChannels();
        setupChat();
        setupVoice();
        openDrawer(false);
        loadGuilds();
    }

    private void setupVoice() {
        if (App.inst.voice == null) {
            App.inst.voice = new VoiceClient(null);
        }
        voice = App.inst.voice;
        attachVoiceCallback();
        voiceBar.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (voice.isActive()) startActivity(new Intent(MainActivity.this, CallActivity.class));
            }
        });
        muteBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean m = !voice.isMuted();
                voice.setMuted(m);
                muteBtn.setText(m ? "Unmute" : "Mute");
            }
        });
        deafBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean d = !voice.isDeafened();
                voice.setDeafened(d);
                deafBtn.setText(d ? "Undeaf" : "Deaf");
            }
        });
        findViewById(R.id.hangupbtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                voice.leave();
            }
        });
    }

    private void attachVoiceCallback() {
        if (voice == null) return;
        if (voice.isActive()) {
            voiceBar.setVisibility(View.VISIBLE);
            if (voice.getCurrentState() != null) voiceStatus.setText(voice.getCurrentState());
            muteBtn.setText(voice.isMuted() ? "Unmute" : "Mute");
            deafBtn.setText(voice.isDeafened() ? "Undeaf" : "Deaf");
        } else {
            voiceBar.setVisibility(View.GONE);
        }
        voice.setCallback(new VoiceClient.Callback() {
            public void onState(String state) {
                if (isFinishing()) return;
                if (state == null) {
                    voiceBar.setVisibility(View.GONE);
                } else {
                    voiceBar.setVisibility(View.VISIBLE);
                    voiceStatus.setText(state);
                }
            }

            public void onError(String err) {
                if (isFinishing()) return;
                Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void startIncomingListener() {
        if (listenWs != null || Api.token == null) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    listenWs = new Ws("wss://gateway.discord.gg/?v=10&encoding=json", new Ws.Listener() {
                        public void onText(String msg) {
                            try {
                                JSONObject p = new JSONObject(msg);
                                int op = p.optInt("op", -1);
                                if (!p.isNull("s")) listenSeq = p.optInt("s");
                                if (op == 10) {
                                    long iv = p.getJSONObject("d").getLong("heartbeat_interval");
                                    listenHb = new java.util.Timer();
                                    listenHb.scheduleAtFixedRate(new java.util.TimerTask() {
                                        public void run() {
                                            try {
                                                JSONObject hb = new JSONObject();
                                                hb.put("op", 1);
                                                hb.put("d", listenSeq >= 0 ? listenSeq : JSONObject.NULL);
                                                if (listenWs != null) listenWs.sendText(hb.toString());
                                            } catch (Exception ignored) {}
                                        }
                                    }, iv / 2, iv);
                                    JSONObject props = new JSONObject();
                                    props.put("os", "Android");
                                    props.put("browser", "s1cord");
                                    props.put("device", "GT-I9000");
                                    JSONObject d = new JSONObject();
                                    d.put("token", Api.token);
                                    d.put("intents", 1 | (1 << 7) | (1 << 12));
                                    d.put("properties", props);
                                    JSONObject id = new JSONObject();
                                    id.put("op", 2);
                                    id.put("d", d);
                                    listenWs.sendText(id.toString());
                                } else if (op == 0) {
                                    String t = p.optString("t", "");
                                    JSONObject d = p.optJSONObject("d");
                                    if (("CALL_CREATE".equals(t) || "CALL_UPDATE".equals(t)) && d != null) {
                                        final String cid = d.optString("channel_id", "");
                                        JSONArray ring = d.optJSONArray("ringing");
                                        boolean forMe = false;
                                        for (int i = 0; ring != null && i < ring.length(); i++) {
                                            if (ring.getString(i).equals(Api.myUserId)) {
                                                forMe = true;
                                                break;
                                            }
                                        }
                                        if (forMe && !voice.isActive()) {
                                            Bg.post(new Runnable() {
                                                public void run() { showIncomingCall(cid); }
                                            });
                                        } else if (!forMe && cid.equals(incomingChannelId)) {
                                            Bg.post(new Runnable() {
                                                public void run() { dismissIncomingCall(); }
                                            });
                                        }
                                    } else if ("CALL_DELETE".equals(t) && d != null) {
                                        final String cid = d.optString("channel_id", "");
                                        if (cid.equals(incomingChannelId)) {
                                            Bg.post(new Runnable() {
                                                public void run() { dismissIncomingCall(); }
                                            });
                                        }
                                    }
                                }
                            } catch (Exception ignored) {}
                        }

                        public void onBinary(byte[] data) {}

                        public void onClose(int code, String reason) {
                            listenWs = null;
                            if (listenHb != null) { listenHb.cancel(); listenHb = null; }
                        }
                    });
                    listenWs.connect();
                } catch (Exception ignored) {
                    listenWs = null;
                }
            }
        }).start();
    }

    private void showIncomingCall(final String cid) {
        if (isFinishing() || (incomingDialog != null && incomingDialog.isShowing())) return;
        incomingChannelId = cid;
        Item info = dmInfo.get(cid);
        final String caller = info != null ? info.title : "Discord Call";
        final String av = info != null ? info.icon : null;

        try {
            android.net.Uri uri = android.media.RingtoneManager.getDefaultUri(
                    android.media.RingtoneManager.TYPE_RINGTONE);
            incomingRingtone = android.media.RingtoneManager.getRingtone(this, uri);
            if (incomingRingtone != null) incomingRingtone.play();
        } catch (Exception ignored) {}

        incomingDialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Incoming Call")
                .setMessage(caller + " is calling...")
                .setCancelable(false)
                .setPositiveButton("Answer", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        dismissIncomingCall();
                        voice.join("@me", cid, caller, av, false);
                        startActivity(new Intent(MainActivity.this, CallActivity.class));
                    }
                })
                .setNegativeButton("Decline", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        dismissIncomingCall();
                        new Thread(new Runnable() {
                            public void run() {
                                try { Api.stopRinging(cid); } catch (Exception ignored) {}
                            }
                        }).start();
                    }
                })
                .show();
    }

    private void dismissIncomingCall() {
        incomingChannelId = null;
        if (incomingRingtone != null) {
            try { incomingRingtone.stop(); } catch (Exception ignored) {}
            incomingRingtone = null;
        }
        if (incomingDialog != null) {
            try { incomingDialog.dismiss(); } catch (Exception ignored) {}
            incomingDialog = null;
        }
    }

    protected void onDestroy() {
        super.onDestroy();
        dismissIncomingCall();
        if (listenHb != null) { listenHb.cancel(); listenHb = null; }
        if (listenWs != null) { listenWs.close(); listenWs = null; }
    }

    // ---- Animated Holo Sidebar ----

    private void openDrawer(boolean animate) {
        drawerOpen = true;
        scrim.setVisibility(View.VISIBLE);
        if (!animate) {
            drawer.setTranslationX(0);
            scrim.setAlpha(1f);
            return;
        }
        drawer.animate().translationX(0).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.animate().alpha(1f).setDuration(220).setListener(null).start();
    }

    private void closeDrawer() {
        drawerOpen = false;
        drawer.animate().translationX(-drawerWidthPx).setDuration(200)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.animate().alpha(0f).setDuration(200)
                .setListener(new AnimatorListenerAdapter() {
                    public void onAnimationEnd(Animator a) {
                        if (!drawerOpen) scrim.setVisibility(View.GONE);
                    }
                }).start();
    }

    private void toggleDrawer() {
        if (drawerOpen) closeDrawer();
        else openDrawer(true);
    }

    public boolean dispatchTouchEvent(MotionEvent ev) {
        float edgePx = 28 * getResources().getDisplayMetrics().density;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchStartX = ev.getX();
                touchStartY = ev.getY();
                trackingEdge = !drawerOpen && touchStartX <= edgePx;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = ev.getX() - touchStartX;
                float dy = Math.abs(ev.getY() - touchStartY);
                if (trackingEdge && dx > 36 && dx > dy * 1.5f) {
                    trackingEdge = false;
                    openDrawer(true);
                    return true;
                }
                if (drawerOpen && dx < -48 && -dx > dy * 1.5f && touchStartX > drawerWidthPx * 0.4f) {
                    closeDrawer();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                trackingEdge = false;
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    public void onBackPressed() {
        if (drawerOpen && channelId != null) {
            closeDrawer();
        } else {
            super.onBackPressed();
        }
    }

    // ---- Guilds & Channels ----

    private void setupGuilds() {
        guildAdapter = new BaseAdapter() {
            public int getCount() {
                return guilds.size();
            }

            public Object getItem(int i) {
                return guilds.get(i);
            }

            public long getItemId(int i) {
                return i;
            }

            public View getView(int pos, View v, ViewGroup parent) {
                if (v == null)
                    v = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_guild, parent, false);
                Item it = guilds.get(pos);
                View ind = v.findViewById(R.id.indicator);
                ind.setVisibility(it.id.equals(selectedGuildId) ? View.VISIBLE : View.INVISIBLE);
                ImageView ic = (ImageView) v.findViewById(R.id.icon);
                if (it.id.equals("@me")) {
                    ic.setTag(null);
                    ic.setImageResource(android.R.drawable.ic_menu_myplaces);
                } else {
                    Img.load(ic, it.icon, 64);
                }
                return v;
            }
        };
        guildList.setAdapter(guildAdapter);
        guildList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Item g = guilds.get(pos);
                selectedGuildId = g.id;
                guildAdapter.notifyDataSetChanged();
                loadChannels(g.id);
            }
        });
    }

    private void setupChannels() {
        chanAdapter = new ItemAdapter(this);
        chanList.setAdapter(chanAdapter);
        chanList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Item it = chanAdapter.getItem(pos);
                if ("voice".equals(it.extra)) {
                    closeDrawer();
                    voice.join(selectedGuildId, it.id, it.title, null, false);
                    startActivity(new Intent(MainActivity.this, CallActivity.class));
                    return;
                }
                openChannel(it.id, it.title, it.icon);
            }
        });
    }

    private void loadGuilds() {
        chanProgress.setVisibility(View.VISIBLE);
        Bg.go(new Bg.Job<Object[]>() {
            public Object[] run() throws Exception {
                JSONObject me = Api.me();
                JSONArray g = Api.guilds();
                List<Item> items = new ArrayList<Item>();
                items.add(new Item("@me", "Direct Messages", null));
                for (int i = 0; i < g.length(); i++) {
                    JSONObject o = g.getJSONObject(i);
                    String icon = o.isNull("icon") ? null
                            : "https://cdn.discordapp.com/icons/" + o.getString("id") + "/"
                            + o.getString("icon") + ".png?size=64";
                    items.add(new Item(o.getString("id"), o.getString("name"), icon));
                }
                return new Object[]{me, items};
            }
        }, new Bg.Done<Object[]>() {
            @SuppressWarnings("unchecked")
            public void ok(Object[] r) {
                if (isFinishing()) return;
                JSONObject me = (JSONObject) r[0];
                String n = me.optString("global_name", "");
                if (n.length() == 0 || n.equals("null")) n = me.optString("username");
                getActionBar().setSubtitle(n);
                guilds.clear();
                guilds.addAll((List<Item>) r[1]);
                guildAdapter.notifyDataSetChanged();
                loadChannels(selectedGuildId);
                startIncomingListener();
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                chanProgress.setVisibility(View.GONE);
                Toast.makeText(MainActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
                if (e instanceof Api.ApiException && ((Api.ApiException) e).code == 401) logout();
            }
        });
    }

    private void loadChannels(final String gid) {
        chanProgress.setVisibility(View.VISIBLE);
        chanAdapter.items.clear();
        chanAdapter.notifyDataSetChanged();
        Bg.go(new Bg.Job<List<Item>>() {
            public List<Item> run() throws Exception {
                return gid.equals("@me") ? fetchDms() : fetchGuildChannels(gid);
            }
        }, new Bg.Done<List<Item>>() {
            public void ok(List<Item> r) {
                if (isFinishing() || !gid.equals(selectedGuildId)) return;
                chanProgress.setVisibility(View.GONE);
                chanAdapter.items.clear();
                chanAdapter.items.addAll(r);
                chanAdapter.notifyDataSetChanged();
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                chanProgress.setVisibility(View.GONE);
                Toast.makeText(MainActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static long num(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String avatar(JSONObject u) {
        String h = u.optString("avatar", "");
        if (h.length() > 0 && !h.equals("null"))
            return "https://cdn.discordapp.com/avatars/" + u.optString("id") + "/" + h + ".png?size=64";
        long id = num(u.optString("id"));
        return "https://cdn.discordapp.com/embed/avatars/" + ((id >> 22) % 6) + ".png";
    }

    private List<Item> fetchDms() throws Exception {
        JSONArray a = Api.dms();
        List<JSONObject> l = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i));
        Collections.sort(l, new Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) {
                long a1 = num(x.optString("last_message_id")), b1 = num(y.optString("last_message_id"));
                return a1 == b1 ? 0 : (a1 < b1 ? 1 : -1);
            }
        });
        List<Item> out = new ArrayList<Item>();
        out.add(Item.header("Direct Messages"));
        for (JSONObject c : l) {
            JSONArray rs = c.optJSONArray("recipients");
            String name = c.optString("name", "");
            if (name.length() == 0 || name.equals("null")) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; rs != null && i < rs.length(); i++) {
                    JSONObject u = rs.getJSONObject(i);
                    String n = u.optString("global_name", "");
                    if (n.length() == 0 || n.equals("null")) n = u.optString("username");
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(n);
                }
                name = sb.toString();
            }
            String icon = (rs != null && rs.length() > 0) ? avatar(rs.getJSONObject(0)) : null;
            Item dmIt = new Item(c.getString("id"), name, icon);
            dmInfo.put(dmIt.id, dmIt);
            out.add(dmIt);
        }
        return out;
    }

    private List<Item> fetchGuildChannels(String gid) throws Exception {
        JSONArray a = Api.channels(gid);
        List<JSONObject> cats = new ArrayList<JSONObject>();
        List<JSONObject> chans = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            int t = o.optInt("type");
            if (t == 4) cats.add(o);
            else if (t == 0 || t == 5 || t == 2) chans.add(o);
        }
        Comparator<JSONObject> byPos = new Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) {
                int p = x.optInt("position") - y.optInt("position");
                if (p != 0) return p;
                long d = num(x.optString("id")) - num(y.optString("id"));
                return d == 0 ? 0 : (d < 0 ? -1 : 1);
            }
        };
        Collections.sort(cats, byPos);
        Collections.sort(chans, byPos);
        List<Item> out = new ArrayList<Item>();
        boolean first = true;
        for (JSONObject c : chans) {
            if (c.isNull("parent_id")) {
                if (first) {
                    out.add(Item.header("Channels"));
                    first = false;
                }
                out.add(toChannelItem(c));
            }
        }
        for (JSONObject cat : cats) {
            boolean any = false;
            for (JSONObject c : chans) {
                if (cat.getString("id").equals(c.optString("parent_id"))) {
                    if (!any) {
                        out.add(Item.header(cat.getString("name")));
                        any = true;
                    }
                    out.add(toChannelItem(c));
                }
            }
        }
        return out;
    }

    private static Item toChannelItem(JSONObject c) throws Exception {
        boolean isVoice = c.optInt("type") == 2;
        String label = (isVoice ? "[Voice] " : "# ") + c.getString("name");
        Item it = new Item(c.getString("id"), label, null);
        if (isVoice) it.extra = "voice";
        return it;
    }

    // ---- Chat ----

    private void setupChat() {
        earlier = new Button(this);
        earlier.setText("Load earlier messages");
        earlier.setVisibility(View.GONE);
        earlier.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                loadOlder();
            }
        });
        msgList.addHeaderView(earlier, null, false);

        msgAdapter = new BaseAdapter() {
            public int getCount() {
                return msgs.size();
            }

            public Object getItem(int i) {
                return msgs.get(i);
            }

            public long getItemId(int i) {
                return i;
            }

            public View getView(int pos, View v, ViewGroup parent) {
                if (v == null)
                    v = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_message, parent, false);
                final Msg m = msgs.get(pos);
                ImageView av = (ImageView) v.findViewById(R.id.avatar);
                View head = v.findViewById(R.id.head);
                View.OnClickListener openProf = new View.OnClickListener() {
                    public void onClick(View vw) {
                        openProfile(m.authorId);
                    }
                };
                if (m.showHead) {
                    av.setVisibility(View.VISIBLE);
                    head.setVisibility(View.VISIBLE);
                    av.setOnClickListener(openProf);
                    head.setOnClickListener(openProf);
                    Img.load(av, m.avatar, 64);
                    ((TextView) v.findViewById(R.id.name)).setText(m.author);
                    ((TextView) v.findViewById(R.id.time)).setText(m.timeStr);
                } else {
                    av.setVisibility(View.INVISIBLE);
                    av.setTag(null);
                    av.setOnClickListener(null);
                    head.setVisibility(View.GONE);
                    head.setOnClickListener(null);
                }
                TextView tx = (TextView) v.findViewById(R.id.text);
                tx.setText(m.text);
                tx.setVisibility(m.text.length() == 0 ? View.GONE : View.VISIBLE);
                ImageView att = (ImageView) v.findViewById(R.id.att);
                if (m.img != null) {
                    att.setVisibility(View.VISIBLE);
                    Img.load(att, m.img, 480);
                } else {
                    att.setTag(null);
                    att.setVisibility(View.GONE);
                }
                return v;
            }
        };
        msgList.setAdapter(msgAdapter);

        findViewById(R.id.sendbtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                send();
            }
        });
        findViewById(R.id.attachbtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickImage();
            }
        });
    }

    private void pickImage() {
        if (channelId == null) {
            openDrawer(true);
            return;
        }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        startActivityForResult(Intent.createChooser(i, "Select image"), REQ_IMAGE);
    }

    private void openProfile(String uid) {
        if (uid == null) return;
        Intent i = new Intent(this, ProfileActivity.class);
        i.putExtra("user_id", uid);
        i.putExtra("guild_id", selectedGuildId);
        startActivityForResult(i, REQ_PROFILE);
    }

    protected void onActivityResult(int reqCode, int resCode, Intent data) {
        super.onActivityResult(reqCode, resCode, data);
        if (reqCode == REQ_PROFILE && resCode == RESULT_OK && data != null) {
            String dmId = data.getStringExtra("open_dm_id");
            String dmName = data.getStringExtra("open_dm_name");
            if (dmId != null) {
                selectedGuildId = "@me";
                guildAdapter.notifyDataSetChanged();
                loadChannels("@me");
                openChannel(dmId, dmName != null ? dmName : "DM", null);
            }
            return;
        }
        if (reqCode != REQ_IMAGE || resCode != RESULT_OK || data == null || data.getData() == null) return;
        if (channelId == null || sending) return;
        final android.net.Uri uri = data.getData();
        final String cid = channelId;
        final String caption = input.getText().toString().trim();
        sending = true;
        Toast.makeText(this, "Uploading image...", Toast.LENGTH_SHORT).show();
        Bg.go(new Bg.Job<Object>() {
            public Object run() throws Exception {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                byte[] raw = Api.readAll(in);
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "image/jpeg";
                String ext = mime.contains("png") ? "png" : (mime.contains("gif") ? "gif" : "jpg");
                Api.sendFile(cid, caption, "image." + ext, mime, raw);
                return null;
            }
        }, new Bg.Done<Object>() {
            public void ok(Object r) {
                sending = false;
                input.setText("");
                poll();
            }

            public void fail(Exception e) {
                sending = false;
                Toast.makeText(MainActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openChannel(final String id, String title, String iconUrl) {
        channelId = id;
        currentChannelAvatar = iconUrl;
        isDmChannel = "@me".equals(selectedGuildId);
        if (callMenuItem != null) callMenuItem.setVisible(isDmChannel);
        setTitle(title);
        input.setHint("Message " + title);
        closeDrawer();
        Bg.cancel(poller);
        msgs.clear();
        msgAdapter.notifyDataSetChanged();
        earlier.setVisibility(View.GONE);
        chatEmpty.setVisibility(View.GONE);
        chatProgress.setVisibility(View.VISIBLE);
        msgList.setAlpha(0f);

        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(id, ""));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                if (isFinishing() || !id.equals(channelId)) return;
                chatProgress.setVisibility(View.GONE);
                msgs.addAll(r);
                relayout();
                msgAdapter.notifyDataSetChanged();
                msgList.setSelection(msgList.getCount() - 1);
                msgList.animate().alpha(1f).setDuration(180).start();
                earlier.setVisibility(r.size() >= 50 ? View.VISIBLE : View.GONE);
                scheduleNext();
            }

            public void fail(Exception e) {
                if (isFinishing() || !id.equals(channelId)) return;
                chatProgress.setVisibility(View.GONE);
                chatEmpty.setVisibility(View.VISIBLE);
                chatEmpty.setText(Api.describe(e));
            }
        });
    }

    protected void onResume() {
        super.onResume();
        resumed = true;
        attachVoiceCallback();
        if (channelId != null && !msgs.isEmpty()) scheduleNext();
    }

    protected void onPause() {
        super.onPause();
        resumed = false;
        Bg.cancel(poller);
    }

    private void scheduleNext() {
        Bg.cancel(poller);
        if (resumed && channelId != null) Bg.postDelayed(poller, 3500);
    }

    private void poll() {
        if (!resumed || polling || channelId == null) {
            scheduleNext();
            return;
        }
        polling = true;
        final String cid = channelId;
        final String after = msgs.isEmpty() ? "" : "&after=" + msgs.get(msgs.size() - 1).id;
        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(cid, after));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                polling = false;
                if (isFinishing() || !cid.equals(channelId)) return;
                if (!r.isEmpty()) {
                    boolean atBottom = msgList.getLastVisiblePosition() >= msgList.getCount() - 2;
                    msgs.addAll(r);
                    while (msgs.size() > 200) msgs.remove(0);
                    relayout();
                    msgAdapter.notifyDataSetChanged();
                    if (atBottom) msgList.setSelection(msgList.getCount() - 1);
                }
                scheduleNext();
            }

            public void fail(Exception e) {
                polling = false;
                scheduleNext();
            }
        });
    }

    private void loadOlder() {
        if (loadingOlder || msgs.isEmpty() || channelId == null) return;
        loadingOlder = true;
        earlier.setEnabled(false);
        final String cid = channelId;
        final String before = "&before=" + msgs.get(0).id;
        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(cid, before));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                loadingOlder = false;
                earlier.setEnabled(true);
                if (isFinishing() || !cid.equals(channelId)) return;
                msgs.addAll(0, r);
                relayout();
                msgAdapter.notifyDataSetChanged();
                msgList.setSelection(r.size());
                if (r.size() < 50) earlier.setVisibility(View.GONE);
            }

            public void fail(Exception e) {
                loadingOlder = false;
                earlier.setEnabled(true);
                Toast.makeText(MainActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void send() {
        if (channelId == null) {
            openDrawer(true);
            return;
        }
        final String cid = channelId;
        final String t = input.getText().toString().trim();
        if (t.length() == 0 || sending) return;
        sending = true;
        Bg.go(new Bg.Job<Object>() {
            public Object run() throws Exception {
                Api.send(cid, t);
                return null;
            }
        }, new Bg.Done<Object>() {
            public void ok(Object r) {
                sending = false;
                input.setText("");
                poll();
            }

            public void fail(Exception e) {
                sending = false;
                Toast.makeText(MainActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void relayout() {
        for (int i = 0; i < msgs.size(); i++) {
            Msg m = msgs.get(i);
            if (i == 0) {
                m.showHead = true;
                continue;
            }
            Msg p = msgs.get(i - 1);
            m.showHead = !(p.authorId.equals(m.authorId) && m.time - p.time < 7 * 60 * 1000);
        }
    }

    private void logout() {
        App.inst.prefs().edit().remove("token").commit();
        Api.token = null;
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    public boolean onCreateOptionsMenu(Menu m) {
        getMenuInflater().inflate(R.menu.home, m);
        callMenuItem = m.findItem(R.id.menu_call);
        if (callMenuItem != null) callMenuItem.setVisible(isDmChannel && channelId != null);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) {
            toggleDrawer();
            return true;
        }
        if (it.getItemId() == R.id.menu_call) {
            if (channelId != null) {
                if (!voice.isActive()) {
                    voice.join("@me", channelId, String.valueOf(getTitle()), currentChannelAvatar, true);
                }
                startActivity(new Intent(this, CallActivity.class));
            }
            return true;
        }
        if (it.getItemId() == R.id.menu_refresh) {
            loadGuilds();
            return true;
        }
        if (it.getItemId() == R.id.menu_profile) {
            openProfile(Api.myUserId != null ? Api.myUserId : "@me");
            return true;
        }
        if (it.getItemId() == R.id.menu_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        if (it.getItemId() == R.id.menu_logout) {
            logout();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }

    // ---- Message Parsing ----

    private static final Pattern MENTION = Pattern.compile("<@!?(\\d+)>");
    private static final Pattern CHAN = Pattern.compile("<#(\\d+)>");
    private static final Pattern ROLE = Pattern.compile("<@&(\\d+)>");
    private static final Pattern EMOJI = Pattern.compile("<a?:(\\w+):\\d+>");

    private String name(JSONObject u) {
        String n = u.optString("global_name", "");
        if (n.length() == 0 || n.equals("null")) n = u.optString("username");
        return n;
    }

    private long parseTime(String iso) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(iso.substring(0, 19)).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    private String fmtTime(long t) {
        Date d = new Date(t);
        String time = DateFormat.getTimeFormat(this).format(d);
        Date now = new Date();
        java.text.DateFormat df = DateFormat.getDateFormat(this);
        if (df.format(d).equals(df.format(now))) return "Today at " + time;
        return df.format(d) + " " + time;
    }

    private List<Msg> parse(JSONArray a) throws Exception {
        List<Msg> out = new ArrayList<Msg>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Msg m = new Msg();
            m.id = o.getString("id");
            m.idNum = Long.parseLong(m.id);
            JSONObject au = o.getJSONObject("author");
            m.authorId = au.optString("id");
            m.author = name(au);
            String h = au.optString("avatar", "");
            if (h.length() > 0 && !h.equals("null"))
                m.avatar = "https://cdn.discordapp.com/avatars/" + m.authorId + "/" + h + ".png?size=64";
            else
                m.avatar = "https://cdn.discordapp.com/embed/avatars/" + ((Long.parseLong(m.authorId) >> 22) % 6) + ".png";
            m.time = parseTime(o.optString("timestamp"));
            m.timeStr = fmtTime(m.time);

            String text = o.optString("content", "");
            Map<String, String> names = new HashMap<String, String>();
            JSONArray ms = o.optJSONArray("mentions");
            for (int k = 0; ms != null && k < ms.length(); k++) {
                JSONObject u = ms.getJSONObject(k);
                names.put(u.optString("id"), name(u));
            }
            text = sub(MENTION, text, names, "@");
            text = sub(CHAN, text, null, "#");
            text = sub(ROLE, text, null, "@");
            text = EMOJI.matcher(text).replaceAll(":$1:");

            StringBuilder sb = new StringBuilder(text);
            JSONArray at = o.optJSONArray("attachments");
            for (int k = 0; at != null && k < at.length(); k++) {
                JSONObject f = at.getJSONObject(k);
                String ct = f.optString("content_type", "");
                if (ct.startsWith("image/") && m.img == null) {
                    String u = f.optString("proxy_url", f.optString("url"));
                    m.img = u + (u.indexOf('?') >= 0 ? "&" : "?") + "width=480&height=480&format=png";
                } else {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("[file] ").append(f.optString("filename"));
                }
            }
            JSONArray em = o.optJSONArray("embeds");
            for (int k = 0; em != null && k < em.length(); k++) {
                JSONObject e = em.getJSONObject(k);
                String t = e.optString("title", ""), d = e.optString("description", "");
                if (m.img == null) {
                    JSONObject im = e.optJSONObject("image");
                    if (im == null) im = e.optJSONObject("thumbnail");
                    if (im != null && im.has("proxy_url")) {
                        String u = im.optString("proxy_url");
                        m.img = u + (u.indexOf('?') >= 0 ? "&" : "?") + "width=480&height=480&format=png";
                    }
                }
                if (t.length() > 0 || d.length() > 0) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("| ").append(t);
                    if (t.length() > 0 && d.length() > 0) sb.append('\n');
                    if (d.length() > 0) sb.append(d.length() > 300 ? d.substring(0, 300) + "..." : d);
                }
            }
            int type = o.optInt("type");
            if (sb.length() == 0 && m.img == null && type != 0 && type != 19)
                sb.append("[system message]");
            else if (sb.length() == 0 && m.img == null) sb.append("[unsupported content]");
            m.text = sb.toString();
            out.add(m);
        }
        Collections.sort(out, new Comparator<Msg>() {
            public int compare(Msg x, Msg y) {
                return x.idNum == y.idNum ? 0 : (x.idNum < y.idNum ? -1 : 1);
            }
        });
        return out;
    }

    private static String sub(Pattern p, String s, Map<String, String> names, String prefix) {
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String n = names == null ? null : names.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(prefix + (n != null ? n : "unknown")));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
