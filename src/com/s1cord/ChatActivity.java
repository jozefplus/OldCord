package com.s1cord;

import android.app.Activity;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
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

public class ChatActivity extends Activity {
    static class Msg {
        String id, authorId, author, avatar, text, img, timeStr;
        long idNum, time;
        boolean showHead = true;
    }

    private final List<Msg> msgs = new ArrayList<Msg>();
    private BaseAdapter adapter;
    private ListView list;
    private EditText input;
    private View progress;
    private Button earlier;
    private String channelId;
    private boolean resumed, polling, loadingOlder, sending;
    private final Runnable poller = new Runnable() {
        public void run() {
            poll();
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.chat);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        channelId = getIntent().getStringExtra("id");
        setTitle(getIntent().getStringExtra("name"));
        list = (ListView) findViewById(R.id.list);
        input = (EditText) findViewById(R.id.input);
        progress = findViewById(R.id.progress);

        earlier = new Button(this);
        earlier.setText("Load earlier messages");
        earlier.setVisibility(View.GONE);
        earlier.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                loadOlder();
            }
        });
        list.addHeaderView(earlier, null, false);

        adapter = new BaseAdapter() {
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
                    v = LayoutInflater.from(ChatActivity.this).inflate(R.layout.row_message, parent, false);
                Msg m = msgs.get(pos);
                ImageView av = (ImageView) v.findViewById(R.id.avatar);
                View head = v.findViewById(R.id.head);
                if (m.showHead) {
                    av.setVisibility(View.VISIBLE);
                    head.setVisibility(View.VISIBLE);
                    Img.load(av, m.avatar, 64);
                    ((TextView) v.findViewById(R.id.name)).setText(m.author);
                    ((TextView) v.findViewById(R.id.time)).setText(m.timeStr);
                } else {
                    av.setVisibility(View.INVISIBLE);
                    av.setTag(null);
                    head.setVisibility(View.GONE);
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
        list.setAdapter(adapter);

        findViewById(R.id.sendbtn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                send();
            }
        });

        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(channelId, ""));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                msgs.addAll(r);
                relayout();
                adapter.notifyDataSetChanged();
                list.setSelection(list.getCount() - 1);
                earlier.setVisibility(r.size() >= 50 ? View.VISIBLE : View.GONE);
                scheduleNext();
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                Toast.makeText(ChatActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
            }
        });
    }

    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!msgs.isEmpty()) scheduleNext();
    }

    protected void onPause() {
        super.onPause();
        resumed = false;
        Bg.cancel(poller);
    }

    private void scheduleNext() {
        Bg.cancel(poller);
        if (resumed) Bg.postDelayed(poller, 3500);
    }

    private void poll() {
        if (!resumed || polling) {
            scheduleNext();
            return;
        }
        polling = true;
        final String after = msgs.isEmpty() ? "" : "&after=" + msgs.get(msgs.size() - 1).id;
        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(channelId, after));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                polling = false;
                if (isFinishing()) return;
                if (!r.isEmpty()) {
                    boolean atBottom = list.getLastVisiblePosition() >= list.getCount() - 2;
                    msgs.addAll(r);
                    relayout();
                    adapter.notifyDataSetChanged();
                    if (atBottom) list.setSelection(list.getCount() - 1);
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
        if (loadingOlder || msgs.isEmpty()) return;
        loadingOlder = true;
        earlier.setEnabled(false);
        final String before = "&before=" + msgs.get(0).id;
        Bg.go(new Bg.Job<List<Msg>>() {
            public List<Msg> run() throws Exception {
                return parse(Api.messages(channelId, before));
            }
        }, new Bg.Done<List<Msg>>() {
            public void ok(List<Msg> r) {
                loadingOlder = false;
                earlier.setEnabled(true);
                if (isFinishing()) return;
                msgs.addAll(0, r);
                relayout();
                adapter.notifyDataSetChanged();
                list.setSelection(r.size());
                if (r.size() < 50) earlier.setVisibility(View.GONE);
            }

            public void fail(Exception e) {
                loadingOlder = false;
                earlier.setEnabled(true);
                Toast.makeText(ChatActivity.this, Api.describe(e), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void send() {
        final String t = input.getText().toString().trim();
        if (t.length() == 0 || sending) return;
        sending = true;
        Bg.go(new Bg.Job<Object>() {
            public Object run() throws Exception {
                Api.send(channelId, t);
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
                Toast.makeText(ChatActivity.this, Api.describe(e), Toast.LENGTH_LONG).show();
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

    // ---- parsing ----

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

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }
}
