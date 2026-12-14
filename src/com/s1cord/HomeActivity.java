package com.s1cord;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class HomeActivity extends Activity {
    private ItemAdapter adapter;
    private View progress;
    private TextView empty;

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.list);
        progress = findViewById(R.id.progress);
        empty = (TextView) findViewById(R.id.empty);
        ListView lv = (ListView) findViewById(R.id.list);
        adapter = new ItemAdapter(this);
        lv.setAdapter(adapter);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Item it = adapter.getItem(pos);
                Intent i = new Intent(HomeActivity.this, ChannelsActivity.class);
                i.putExtra("id", it.id);
                i.putExtra("name", it.title);
                startActivity(i);
            }
        });
        load();
    }

    private void load() {
        progress.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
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
                progress.setVisibility(View.GONE);
                JSONObject me = (JSONObject) r[0];
                String n = me.optString("global_name", "");
                if (n.length() == 0 || n.equals("null")) n = me.optString("username");
                getActionBar().setSubtitle(n);
                adapter.items.clear();
                adapter.items.addAll((List<Item>) r[1]);
                adapter.notifyDataSetChanged();
            }

            public void fail(Exception e) {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                empty.setVisibility(View.VISIBLE);
                empty.setText(Api.describe(e));
                if (e instanceof Api.ApiException && ((Api.ApiException) e).code == 401) logout();
            }
        });
    }

    private void logout() {
        App.inst.prefs().edit().remove("token").commit();
        Api.token = null;
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    public boolean onCreateOptionsMenu(Menu m) {
        getMenuInflater().inflate(R.menu.home, m);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == R.id.menu_refresh) {
            load();
            return true;
        }
        if (it.getItemId() == R.id.menu_logout) {
            logout();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }
}
