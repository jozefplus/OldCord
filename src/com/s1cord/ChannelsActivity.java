package com.s1cord;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class ChannelsActivity extends Activity {
    private ItemAdapter adapter;
    private View progress;
    private TextView empty;
    private String guildId;

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.list);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        guildId = getIntent().getStringExtra("id");
        setTitle(getIntent().getStringExtra("name"));
        progress = findViewById(R.id.progress);
        empty = (TextView) findViewById(R.id.empty);
        ListView lv = (ListView) findViewById(R.id.list);
        adapter = new ItemAdapter(this);
        lv.setAdapter(adapter);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Item it = adapter.getItem(pos);
                Intent i = new Intent(ChannelsActivity.this, ChatActivity.class);
                i.putExtra("id", it.id);
                i.putExtra("name", it.title);
                startActivity(i);
            }
        });
        load();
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

    private List<Item> loadDms() throws Exception {
        JSONArray a = Api.dms();
        final List<JSONObject> l = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i));
        Collections.sort(l, new Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) {
                long a1 = num(x.optString("last_message_id")), b1 = num(y.optString("last_message_id"));
                return a1 == b1 ? 0 : (a1 < b1 ? 1 : -1);
            }
        });
        List<Item> out = new ArrayList<Item>();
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
            out.add(new Item(c.getString("id"), name, icon));
        }
        return out;
    }

    private List<Item> loadGuild() throws Exception {
        JSONArray a = Api.channels(guildId);
        final List<JSONObject> cats = new ArrayList<JSONObject>();
        final List<JSONObject> chans = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            int t = o.optInt("type");
            if (t == 4) cats.add(o);
            else if (t == 0 || t == 5) chans.add(o);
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
                out.add(new Item(c.getString("id"), "# " + c.getString("name"), null));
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
                    out.add(new Item(c.getString("id"), "# " + c.getString("name"), null));
                }
            }
        }
        return out;
    }

    private void load() {
        Bg.go(new Bg.Job<List<Item>>() {
            public List<Item> run() throws Exception {
                return guildId.equals("@me") ? loadDms() : loadGuild();
            }
        }, new Bg.Done<List<Item>>() {
            public void ok(List<Item> r) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                adapter.items.addAll(r);
                adapter.notifyDataSetChanged();
                if (r.isEmpty()) {
                    empty.setVisibility(View.VISIBLE);
                    empty.setText("Nothing here");
                }
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                empty.setVisibility(View.VISIBLE);
                empty.setText(Api.describe(e));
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
