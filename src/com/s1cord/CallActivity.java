package com.s1cord;

import android.app.Activity;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/** Full-screen Holo Voice Call UI. */
public class CallActivity extends Activity {
    private TextView statusView, timerView;
    private Button muteBtn, speakerBtn, deafBtn;
    private final Runnable ticker = new Runnable() {
        public void run() {
            updateTimer();
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.call);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        setTitle("Voice Call");

        TextView nameView = (TextView) findViewById(R.id.callname);
        statusView = (TextView) findViewById(R.id.callstatus);
        timerView = (TextView) findViewById(R.id.calltimer);
        ImageView avatarView = (ImageView) findViewById(R.id.callavatar);
        muteBtn = (Button) findViewById(R.id.callmute);
        speakerBtn = (Button) findViewById(R.id.callspeaker);
        deafBtn = (Button) findViewById(R.id.calldeaf);

        final VoiceClient vc = App.inst.voice;
        if (vc == null || !vc.isActive()) {
            finish();
            return;
        }

        nameView.setText(vc.getTargetName() != null ? vc.getTargetName() : "Voice Call");
        if (vc.getCurrentState() != null) statusView.setText(vc.getCurrentState());
        if (vc.getTargetAvatar() != null) Img.load(avatarView, vc.getTargetAvatar(), 192);

        syncButtons(vc);

        vc.setCallback(new VoiceClient.Callback() {
            public void onState(String state) {
                if (isFinishing()) return;
                if (state == null) {
                    finish();
                } else {
                    statusView.setText(state);
                }
            }

            public void onError(String err) {
                if (!isFinishing()) Toast.makeText(CallActivity.this, err, Toast.LENGTH_LONG).show();
            }
        });

        muteBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                vc.setMuted(!vc.isMuted());
                syncButtons(vc);
            }
        });
        speakerBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                vc.setSpeaker(!vc.isSpeaker());
                syncButtons(vc);
            }
        });
        deafBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                vc.setDeafened(!vc.isDeafened());
                syncButtons(vc);
            }
        });
        findViewById(R.id.callend).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                vc.leave();
                finish();
            }
        });

        updateTimer();
    }

    private void syncButtons(VoiceClient vc) {
        muteBtn.setText(vc.isMuted() ? "Unmute" : "Mute");
        speakerBtn.setText(vc.isSpeaker() ? "Speaker On" : "Earpiece");
        deafBtn.setText(vc.isDeafened() ? "Undeaf" : "Deaf");
    }

    private void updateTimer() {
        VoiceClient vc = App.inst.voice;
        if (vc != null && vc.isActive()) {
            long start = vc.getConnectedAtMs();
            if (start > 0) {
                long sec = (System.currentTimeMillis() - start) / 1000;
                timerView.setText(String.format("%02d:%02d", sec / 60, sec % 60));
            }
            Bg.postDelayed(ticker, 1000);
        }
    }

    protected void onDestroy() {
        super.onDestroy();
        Bg.cancel(ticker);
    }

    public boolean onOptionsItemSelected(MenuItem it) {
        if (it.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(it);
    }
}
