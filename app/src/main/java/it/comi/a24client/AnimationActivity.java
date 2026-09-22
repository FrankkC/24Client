package it.comi.a24client;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import it.comi.a24client.calib.AnimSettings;
import it.comi.a24client.calib.ClockSession;

/**
 * Choose the choreography the hands play on a minute change, and how often it plays.
 * Both are settings the Master already has (ANIMCFG); this screen only reads and writes
 * them, and never touches the other choreography parameters.
 */
public class AnimationActivity extends Activity {

    private static final String TAG = "Animation";
    private static final int[] TYPES = {AnimSettings.TYPE_DIRECT, AnimSettings.TYPE_SWEEP, AnimSettings.TYPE_SPIN};
    private static final String[] TYPE_LABELS = {
            "Diretta — ogni lancetta va alla nuova cifra per la via piu' breve",
            "Spazzata — tutte le lancette a un angolo comune, poi alla cifra",
            "Giri — ogni lancetta fa dei giri completi e atterra sulla cifra",
    };
    private static final int[] EVERY = {
            AnimSettings.EVERY_OFF, AnimSettings.EVERY_MINUTE, AnimSettings.EVERY_TEN, AnimSettings.EVERY_HOUR};
    private static final String[] EVERY_LABELS = {
            "Mai — le lancette vanno alla cifra senza coreografia",
            "Ogni minuto",
            "Ogni 10 minuti",
            "Ogni ora",
    };

    private ClockSession session;
    private RadioGroup typeGroup, everyGroup;
    private TextView statusView, currentView, logView;
    private Button readButton, applyButton, playButton;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(titleRow);
        TextView title = new TextView(this);
        title.setText("ANIMAZIONI");
        title.setTextSize(18);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(title);
        Button close = new Button(this);
        close.setText(L.t("✕ Chiudi", "✕ Close"));
        close.setOnClickListener(v -> finish());
        titleRow.addView(close);

        currentView = new TextView(this);
        currentView.setPadding(0, 8, 0, 8);
        currentView.setText(L.t("Impostazione attuale: sconosciuta", "Current setting: unknown"));
        root.addView(currentView);

        root.addView(sectionLabel("Tipo di animazione"));
        typeGroup = new RadioGroup(this);
        for (int i = 0; i < TYPES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(1000 + i);
            rb.setText(TYPE_LABELS[i]);
            rb.setTextSize(13);
            typeGroup.addView(rb);
        }
        root.addView(typeGroup);

        root.addView(sectionLabel("Quando farla"));
        everyGroup = new RadioGroup(this);
        for (int i = 0; i < EVERY.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(2000 + i);
            rb.setText(EVERY_LABELS[i]);
            rb.setTextSize(13);
            everyGroup.addView(rb);
        }
        root.addView(everyGroup);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, 12, 0, 0);
        root.addView(buttons);
        readButton = button("LEGGI", v -> readSettings());
        applyButton = button("APPLICA", v -> applySettings());
        playButton = button("PROVA ORA", v -> playNow());
        buttons.addView(readButton, weight());
        buttons.addView(applyButton, weight());
        buttons.addView(playButton, weight());

        statusView = new TextView(this);
        statusView.setPadding(0, 12, 0, 4);
        root.addView(statusView);

        TextView note = new TextView(this);
        note.setTextSize(11);
        note.setTextColor(Color.GRAY);
        note.setText(L.t(
                "Le impostazioni restano finche' l'orologio resta acceso: al riavvio "
                        + "tornano ai valori di fabbrica (Spazzata, ogni ora).",
                "The settings last while the clock stays on: a restart puts them back to "
                        + "the factory ones (Sweep, every hour)."));
        root.addView(note);

        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextColor(Color.GRAY);
        logView.setMaxLines(3);
        root.addView(logView);

        setContentView(root);
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setPadding(0, 12, 0, 0);
        return tv;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        session = new ClockSession(this, this::appendLog);
        App.getInstance().setMessageListener(message -> session.onMessage(message));
        readSettings();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!busy) {
            App.getInstance().setMessageListener(null);
        }
    }

    private void readSettings() {
        runTask("LEGGI", () -> {
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            AnimSettings settings = session.link.readAnimSettings();
            if (settings == null) {
                setStatus(L.t("L'orologio non ha risposto.", "The clock did not answer."));
                return;
            }
            showSettings(settings);
            setStatus(L.t("Impostazione letta dall'orologio.", "Setting read from the clock."));
        });
    }

    private void applySettings() {
        int typeIndex = indexOf(typeGroup, 1000);
        int everyIndex = indexOf(everyGroup, 2000);
        if (typeIndex < 0 || everyIndex < 0) {
            toast(L.t("Scegli il tipo e quando farla.", "Choose the kind and when to run it."));
            return;
        }
        final int type = TYPES[typeIndex];
        final int every = EVERY[everyIndex];
        runTask("APPLICA", () -> {
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            AnimSettings settings = session.link.writeAnimSettings(type, every);
            if (settings == null) {
                setStatus(L.t("L'orologio ha rifiutato l'impostazione.", "The clock refused the setting."));
                return;
            }
            showSettings(settings);
            setStatus(L.t("Impostato: ", "Set: ") + settings.describe() + ".");
        });
    }

    private void playNow() {
        runTask("PROVA", () -> {
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            String reply = session.link.playAnimation();
            setStatus(reply.startsWith("OK")
                    ? "Animazione avviata, guarda l'orologio."
                    : reply.replace("ERR ANIM ", "Non posso: "));
        });
    }

    private void showSettings(AnimSettings settings) {
        runOnUiThread(() -> {
            currentView.setText(L.t("Impostazione attuale: ", "Current setting: ") + settings.describe());
            select(typeGroup, 1000, indexIn(TYPES, settings.type()));
            select(everyGroup, 2000, indexIn(EVERY, settings.every()));
        });
    }

    private static int indexIn(int[] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return -1;
    }

    private void select(RadioGroup group, int base, int index) {
        if (index >= 0) {
            group.check(base + index);
        } else {
            group.clearCheck();
        }
    }

    private int indexOf(RadioGroup group, int base) {
        int id = group.getCheckedRadioButtonId();
        return id < 0 ? -1 : id - base;
    }

    private interface Task {
        void run() throws Exception;
    }

    private void runTask(String name, Task task) {
        if (busy) {
            return;
        }
        busy = true;
        setButtonsEnabled(false);
        new Thread(() -> {
            try {
                task.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.e(TAG, name, e);
                setStatus(name + " fallito: " + e);
            } finally {
                busy = false;
                setButtonsEnabled(true);
            }
        }, "anim-" + name).start();
    }

    private void setButtonsEnabled(boolean enabled) {
        runOnUiThread(() -> {
            readButton.setEnabled(enabled);
            applyButton.setEnabled(enabled);
            playButton.setEnabled(enabled);
        });
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText(text));
    }

    private void appendLog(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Log.d(TAG, text);
        runOnUiThread(() -> logView.setText(text));
    }

    private void toast(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }
}
