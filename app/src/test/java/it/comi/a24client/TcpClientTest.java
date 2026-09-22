package it.comi.a24client;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The failure this pins down: when the Master drops the telnet client (which it does while
 * the app is in the background taking the photo), a send still looks like a success because
 * PrintWriter swallows IOExceptions, and the caller waits for a reply that can never come.
 * The screen must be able to tell, so that it reconnects instead of reporting a failed
 * correction.
 */
public class TcpClientTest {

    @Test
    public void noticesWhenTheServerClosesTheConnection() throws Exception {
        ServerSocket server = new ServerSocket(0);
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch gotLine = new CountDownLatch(1);
        final Socket[] accepted = new Socket[1];

        Thread serverThread = new Thread(() -> {
            try {
                Socket s = server.accept();
                accepted[0] = s;
                PrintWriter out = new PrintWriter(s.getOutputStream(), true);
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                String line = in.readLine();
                if ("ECHO".equals(line)) {
                    out.println("OK ECHO");
                    gotLine.countDown();
                }
            } catch (Exception ignored) {
                // the test closes the socket underneath
            }
        });
        serverThread.start();

        final CountDownLatch replies = new CountDownLatch(1);
        final String[] received = new String[1];
        TcpClient client = new TcpClient(
                new TcpClient.OnConnection() {
                    @Override
                    public void connected(String message) {
                        connected.countDown();
                    }

                    @Override
                    public void connectionFailed(String message) {
                        connected.countDown();
                    }
                },
                message -> {
                    received[0] = message;
                    replies.countDown();
                });
        Thread clientThread = new Thread(() -> client.run("127.0.0.1", String.valueOf(server.getLocalPort())));
        clientThread.start();

        assertTrue(connected.await(3, TimeUnit.SECONDS));
        client.sendMessage("ECHO");
        assertTrue("server never saw the command", gotLine.await(3, TimeUnit.SECONDS));
        assertTrue("client never saw the reply", replies.await(3, TimeUnit.SECONDS));
        assertTrue(client.isConnected());
        assertFalse(client.hasWriteError());

        // The server goes away, as the Master does when it drops the single telnet client.
        accepted[0].close();
        server.close();

        long deadline = System.currentTimeMillis() + 3000;
        while (client.isConnected() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertFalse("a dropped connection must not still look connected", client.isConnected());
        clientThread.join(2000);
    }
}
