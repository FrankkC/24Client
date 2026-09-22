package it.comi.a24client;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.AsyncTask;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Color;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "it.comi.a24client.network";
    private static final String KEY_LAST_HOST = "last_host";
    private static final String DEFAULT_HOST = "24clocks-master.local";
    private static final int DEFAULT_TCP_PORT = 23;
    private static final int PROBE_CONNECT_TIMEOUT_MS = 700;

    private TcpClient mTcpClient;
    private RecyclerView logRecyclerView;
    private LogAdapter logAdapter;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private Button connectButton;
    private Button sendButton;
    private EditText dataEditText;
    private Button finetuneButton;
    private Button calibrationButton;
    private Button animationButton;
    private EditText hostnameEditText;

    // Quick command buttons that need enable/disable
    private Button[] commandButtons;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        // === ROW 1: IP + CONNECT ===
        LinearLayout ipRow = new LinearLayout(this);
        ipRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(ipRow);

        hostnameEditText = new EditText(this);
        String lastHost = loadCachedHost();
        hostnameEditText.setText(lastHost.isEmpty() ? DEFAULT_HOST : lastHost);
        hostnameEditText.setSingleLine(true);
        hostnameEditText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        ipRow.addView(hostnameEditText);

        connectButton = new Button(this);
        connectButton.setText(L.t("COLLEGA", "CONNECT"));
        connectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mTcpClient != null && mTcpClient.isConnected()) {
                    mTcpClient.stopClient();
                    mTcpClient = null;
                    App.getInstance().setTcpClient(null);
                    setConnectedStatus(false);
                } else {
                    new ConnectTask().execute(hostnameEditText.getText().toString(), String.valueOf(DEFAULT_TCP_PORT));
                }
            }
        });
        ipRow.addView(connectButton);

        // === ROW 2: Quick Commands label ===
        TextView cmdLabel = new TextView(this);
        cmdLabel.setText(L.t("Comandi:", "Commands:"));
        cmdLabel.setPadding(0, 16, 0, 4);
        root.addView(cmdLabel);

        // === ROW 3: Quick command buttons - row 1 ===
        LinearLayout cmdRow1 = new LinearLayout(this);
        cmdRow1.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(cmdRow1);

        Button btnSetntp = makeCommandButton("SETNTP", "SETNTP");
        Button btnSethome = makeCommandButton("SETHOME", "SETHOME");
        Button btnSetzero = makeCommandButton("SETZERO", "SETZERO");
        Button btnGetpos = makeCommandButton("GETPOS", "GETPOS");

        cmdRow1.addView(btnSetntp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow1.addView(btnSethome, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow1.addView(btnSetzero, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow1.addView(btnGetpos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        // === ROW 4: Quick command buttons - row 2 ===
        LinearLayout cmdRow2 = new LinearLayout(this);
        cmdRow2.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(cmdRow2);

        Button btnLedOn = makeCommandButton("LED ON", "SETLED=1");
        Button btnLedOff = makeCommandButton("LED OFF", "SETLED=0");
        Button btnDebug = makeCommandButton("DEBUG", "DEBUG");
        Button btnUptime = makeCommandButton("UPTIME", "UPTIME");

        cmdRow2.addView(btnLedOn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow2.addView(btnLedOff, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow2.addView(btnDebug, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        cmdRow2.addView(btnUptime, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        commandButtons = new Button[]{btnSetntp, btnSethome, btnSetzero, btnGetpos, btnLedOn, btnLedOff, btnDebug, btnUptime};

        // === ROW 5: FINETUNE and CALIBRAZIONE buttons ===
        LinearLayout screensRow = new LinearLayout(this);
        screensRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(screensRow);

        finetuneButton = new Button(this);
        finetuneButton.setText("FINETUNE \u25B6");
        shrinkToOneLine(finetuneButton);
        finetuneButton.setEnabled(false);
        finetuneButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(MainActivity.this, FineTuneActivity.class);
                startActivity(intent);
            }
        });
        screensRow.addView(finetuneButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        calibrationButton = new Button(this);
        calibrationButton.setText(L.t("CALIBRAZIONE \u25B6", "CALIBRATION \u25B6"));
        shrinkToOneLine(calibrationButton);
        calibrationButton.setEnabled(false);
        calibrationButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(MainActivity.this, CalibrationActivity.class);
                startActivity(intent);
            }
        });
        screensRow.addView(calibrationButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        animationButton = new Button(this);
        animationButton.setText(L.t("ANIMAZIONI \u25B6", "ANIMATIONS \u25B6"));
        shrinkToOneLine(animationButton);
        animationButton.setEnabled(false);
        animationButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(MainActivity.this, AnimationActivity.class);
                startActivity(intent);
            }
        });
        screensRow.addView(animationButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        // === ROW 6: Free text + SEND ===
        LinearLayout sendRow = new LinearLayout(this);
        sendRow.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(sendRow);

        dataEditText = new EditText(this);
        dataEditText.setHint(L.t("Comando...", "Command..."));
        dataEditText.setSingleLine(true);
        dataEditText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        sendRow.addView(dataEditText);

        sendButton = new Button(this);
        sendButton.setText(L.t("INVIA", "SEND"));
        sendButton.setEnabled(false);
        sendButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mTcpClient != null) {
                    String cmd = dataEditText.getText().toString();
                    mTcpClient.sendMessage(cmd);
                    appendOutput("> " + cmd);
                }
            }
        });
        sendRow.addView(sendButton);

        // === ROW 7: Output header + clear button ===
        LinearLayout outputHeaderRow = new LinearLayout(this);
        outputHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        outputHeaderRow.setPadding(0, 16, 0, 4);
        root.addView(outputHeaderRow);

        TextView outputLabel = new TextView(this);
        outputLabel.setText(L.t("Risposte:", "Replies:"));
        outputLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        outputHeaderRow.addView(outputLabel);

        Button clearOutputButton = new Button(this);
        clearOutputButton.setText(L.t("PULISCI", "CLEAR"));
        clearOutputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
            logAdapter.clear();
            }
        });
        outputHeaderRow.addView(clearOutputButton);

        logAdapter = new LogAdapter();
        logRecyclerView = new RecyclerView(this);
        logRecyclerView.setBackgroundColor(Color.parseColor("#1a1a2e"));
        logRecyclerView.setPadding(8, 8, 8, 8);
        logRecyclerView.setClipToPadding(false);
        logRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        logRecyclerView.setAdapter(logAdapter);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        root.addView(logRecyclerView, scrollParams);

        setContentView(root);

        // Disable all command buttons initially
        setConnectedStatus(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The calibration screen reconnects on its own whenever the Master drops the client,
        // which it does on every trip to the camera, and puts the new connection in the App.
        // Without adopting it here this screen keeps a dead socket, goes on saying DISCONNECT
        // and sends commands into nothing.
        TcpClient live = App.getInstance().getTcpClient();
        if (live != mTcpClient) {
            mTcpClient = live;
            // That connection was not made here, so its output only reaches the App listener.
            App.getInstance().setMessageListener(this::appendOutput);
        } else {
            // Our own connection already logs directly; a listener would double every line.
            App.getInstance().setMessageListener(null);
        }
        setConnectedStatus(live != null && live.isConnected() && !live.hasWriteError());
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing()) {
            // Close whichever connection is actually live, not the one this screen opened:
            // they differ once the calibration screen has had to reconnect.
            TcpClient live = App.getInstance().getTcpClient();
            if (live != null) {
                live.stopClient();
            }
            if (mTcpClient != null && mTcpClient != live) {
                mTcpClient.stopClient();
            }
            App.getInstance().setTcpClient(null);
        }
    }

    /**
     * Three buttons share one row, so the longest label decides the size of all of them:
     * at the default size CALIBRAZIONE wraps onto a second line and the row goes ragged.
     */
    private static void shrinkToOneLine(Button b) {
        b.setTextSize(11);
        b.setSingleLine(true);
        b.setPadding(4, b.getPaddingTop(), 4, b.getPaddingBottom());
    }

    private Button makeCommandButton(String label, final String command) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextSize(11);
        btn.setPadding(4, 4, 4, 4);
        btn.setEnabled(false);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mTcpClient != null) {
                    mTcpClient.sendMessage(command);
                    appendOutput("> " + command);
                }
            }
        });
        return btn;
    }

    private void appendOutput(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                logAdapter.add(new LogEntry(
                        LogEntry.classify(text),
                        timeFormat.format(new Date()),
                        text
                ));
                logRecyclerView.scrollToPosition(logAdapter.getItemCount() - 1);
            }
        });
    }

    private void setConnectedStatus(final boolean connected) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                connectButton.setText(connected ? L.t("SCOLLEGA", "DISCONNECT") : L.t("COLLEGA", "CONNECT"));
                sendButton.setEnabled(connected);
                finetuneButton.setEnabled(connected);
                calibrationButton.setEnabled(connected);
                animationButton.setEnabled(connected);
                for (Button btn : commandButtons) {
                    btn.setEnabled(connected);
                }
            }
        });
    }

    public class ConnectTask extends AsyncTask<String, String, TcpClient> {

        @Override
        protected TcpClient doInBackground(String... params) {
            final int tcpPort = Integer.parseInt(params[1]);
            final String userHost = params[0].trim();
            String endpoint = null;
            int resolvedPort = tcpPort;

            String cachedHost = loadCachedHost();
            if (!cachedHost.isEmpty() && !cachedHost.equalsIgnoreCase(userHost)) {
                publishProgress(L.t("Provo IP cached: ", "Trying cached IP: ") + cachedHost);
                if (TcpClient.canConnect(cachedHost, tcpPort, PROBE_CONNECT_TIMEOUT_MS)) {
                    endpoint = cachedHost;
                    publishProgress(L.t("Endpoint attivo da cache: ", "Endpoint alive from cache: ") + endpoint);
                }
            }

            if (endpoint == null && !userHost.isEmpty()) {
                publishProgress(L.t("Provo host inserito: ", "Trying the host you typed: ") + userHost);
                if (TcpClient.canConnect(userHost, tcpPort, PROBE_CONNECT_TIMEOUT_MS)) {
                    endpoint = userHost;
                    publishProgress(L.t("Endpoint attivo da input: ", "Endpoint alive from input: ") + endpoint);
                }
            }

            if (endpoint == null) {
                publishProgress(L.t("Discovery broadcast in corso...", "Broadcasting for the clock..."));
                DiscoveryClient.DiscoveryResult result = DiscoveryClient.discover();
                if (result != null && result.host != null && !result.host.isEmpty()) {
                    endpoint = result.host;
                    if (result.port > 0) {
                        resolvedPort = result.port;
                    }
                    publishProgress(L.t("Endpoint trovato via probe: ", "Endpoint found by probe: ") + endpoint + ":" + result.port);
                }
            }

            if (endpoint == null) {
                setConnectedStatus(false);
                publishProgress(L.t("Nessun endpoint raggiungibile (cache/input/probe).", "No endpoint reachable (cache, input or probe)."));
                return null;
            }

            final String resolvedEndpoint = endpoint;
            final int finalPort = resolvedPort;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    hostnameEditText.setText(resolvedEndpoint);
                }
            });

            mTcpClient = new TcpClient(
                    new TcpClient.OnConnection() {
                        @Override
                        public void connected(String message) {
                            saveCachedHost(resolvedEndpoint);
                            App.getInstance().setTcpClient(mTcpClient);
                            setConnectedStatus(true);
                            publishProgress(L.t("Connesso a ", "Connected to ") + resolvedEndpoint + ":" + finalPort);
                        }

                        @Override
                        public void connectionFailed(String message) {
                            setConnectedStatus(false);
                            publishProgress(L.t("Connessione fallita su ", "Connection failed on ") + resolvedEndpoint + ":" + finalPort);
                        }
                    },
                    new TcpClient.OnMessageReceived() {
                        @Override
                        public void messageReceived(String message) {
                            publishProgress(message);
                            // Also forward to the App-level listener (for FineTuneActivity)
                            TcpClient.OnMessageReceived appListener = App.getInstance().getMessageListener();
                            if (appListener != null) {
                                appListener.messageReceived(message);
                            }
                        }
                    }
            );
            mTcpClient.run(resolvedEndpoint, String.valueOf(finalPort));
            return null;
        }

        @Override
        protected void onProgressUpdate(String... values) {
            super.onProgressUpdate(values);
            appendOutput(values[0]);
        }
    }

    private String loadCachedHost() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.getString(KEY_LAST_HOST, "").trim();
    }

    private void saveCachedHost(String host) {
        if (host == null || host.trim().isEmpty()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putString(KEY_LAST_HOST, host.trim()).apply();
    }
}
