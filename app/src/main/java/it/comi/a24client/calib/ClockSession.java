package it.comi.a24client.calib;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import it.comi.a24client.L;
import it.comi.a24client.App;
import it.comi.a24client.TcpClient;

/**
 * Keeps a usable connection to the Master for a screen that sends commands.
 *
 * The Master accepts one telnet client and drops it while the app is in the background,
 * which happens on every trip to the camera. Java hides the resulting write failure, so a
 * command goes out into nothing and the screen waits for a reply that cannot arrive.
 * Every action therefore starts by probing with ECHO and reconnecting if needed.
 */
public final class ClockSession {

    private static final String PREFS_NAME = "it.comi.a24client.network";
    private static final String KEY_LAST_HOST = "last_host";
    private static final String DEFAULT_HOST = "24clocks-master.local";
    private static final int TCP_PORT = 23;
    /** The Master drops commands sent in the first couple of seconds after a client connects. */
    private static final long CONNECT_SETTLE_MS = 2200;

    private final Context context;
    private final ClockLink.Log log;
    public final ClockLink link;

    public ClockSession(Context context, ClockLink.Log log) {
        this.context = context.getApplicationContext();
        this.log = log;
        this.link = new ClockLink(command -> {
            TcpClient client = App.getInstance().getTcpClient();
            if (client != null) {
                client.sendMessage(command);
            }
        }, log);
    }

    /** Route every line from the Master into the link (call from the App listener). */
    public void onMessage(String line) {
        link.onMessage(line);
    }

    /** True when the Master answers, reconnecting first if the link has gone stale. */
    public boolean ensure() throws InterruptedException {
        if (probe()) {
            return true;
        }
        log.log(L.t("Connessione caduta, riconnetto...", "Connection dropped, reconnecting..."));
        return reconnect() && probe();
    }

    private boolean probe() throws InterruptedException {
        TcpClient client = App.getInstance().getTcpClient();
        if (client == null || !client.isConnected() || client.hasWriteError()) {
            return false;
        }
        link.send("ECHO");
        return link.awaitPrefix(2500, "OK ECHO") != null;
    }

    private boolean reconnect() throws InterruptedException {
        TcpClient old = App.getInstance().getTcpClient();
        if (old != null) {
            old.stopClient();
        }
        App.getInstance().setTcpClient(null);
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String host = prefs.getString(KEY_LAST_HOST, "").trim();
        if (host.isEmpty()) {
            host = DEFAULT_HOST;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] connected = {false};
        final TcpClient client = new TcpClient(
                new TcpClient.OnConnection() {
                    @Override
                    public void connected(String message) {
                        connected[0] = true;
                        latch.countDown();
                    }

                    @Override
                    public void connectionFailed(String message) {
                        latch.countDown();
                    }
                },
                message -> {
                    TcpClient.OnMessageReceived listener = App.getInstance().getMessageListener();
                    if (listener != null) {
                        listener.messageReceived(message);
                    }
                });
        final String target = host;
        new Thread(() -> client.run(target, String.valueOf(TCP_PORT)), "clock-tcp").start();
        if (!latch.await(6, TimeUnit.SECONDS) || !connected[0]) {
            log.log(L.t("Riconnessione a ", "Reconnection to ") + target + L.t(" fallita.", " failed."));
            return false;
        }
        App.getInstance().setTcpClient(client);
        log.log(L.t("Riconnesso a ", "Reconnected to ") + target + ".");
        Thread.sleep(CONNECT_SETTLE_MS);
        return true;
    }
}
