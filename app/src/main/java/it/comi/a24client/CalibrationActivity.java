package it.comi.a24client;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

import it.comi.a24client.calib.CornerFinder;
import it.comi.a24client.calib.CalibrationPipeline;
import it.comi.a24client.calib.Calibrator;
import it.comi.a24client.calib.Disambiguator;
import it.comi.a24client.calib.HandDetector;
import it.comi.a24client.calib.ClockLink;
import it.comi.a24client.calib.ClockSession;
import it.comi.a24client.calib.GrayImage;
import it.comi.a24client.calib.HandGeometry;
import it.comi.a24client.calib.OverlayRenderer;
import it.comi.a24client.calib.PhotoLoader;

/**
 * Photo-based hand calibration: put the clock in a known pose, photograph it, measure the
 * physical angle of the 48 hands, and correct the drifted ones with FINETUNE.
 */
public class CalibrationActivity extends Activity {

    private static final String TAG = "Calibration";
    private static final int REQ_CAMERA = 1001;
    private static final int REQ_GALLERY = 1002;
    private static final double POSE_A = 0.0;
    private static final double POSE_B = 90.0;
    /**
     * Second pose, offered only when a clock comes out ambiguous. Moving hand B alone
     * tells the two hands apart: see {@link it.comi.a24client.calib.Disambiguator}.
     */
    private static final double POSE_B_ALT = 120.0;

    private ClockSession session;
    private ClockLink link;
    private it.comi.a24client.calib.PhotoTapView tapView;
    private ImageView overlayView;
    private TextView statusView;
    private TextView logView;
    private LinearLayout listContainer;
    private Button primaryButton, poseButton, liveButton, photoButton, galleryButton, analyzeButton, applyButton, resumeButton;
    private Uri cameraUri;

    /** The B angle currently on the face: the second pose moves it. */
    private double poseBNow = POSE_B;

    private double[] expectedPose;                 // from GETPOS after the pose command
    private CalibrationPipeline.Result lastResult;
    private final List<Calibrator.HandResult> corrections = new ArrayList<>();
    private final Map<Integer, double[]> peaksBeforeMove = new HashMap<>();
    /** Where each hand was last actually seen, so a badly drifted hand keeps its identity. */
    private final double[] lastSeen = new double[HandGeometry.HAND_COUNT];
    /** Error measured just before the last correction sent to each hand, NaN if none. */
    private final double[] errorBeforeCorrection = new double[HandGeometry.HAND_COUNT];
    private boolean awaitingSecondPhoto;
    /** The second pose is offered once per pose, so an unreadable clock cannot block the flow. */
    private boolean secondPoseTried;
    /**
     * Correcting the clock as it stands, showing the time, instead of freezing it in the
     * calibration pose. Whatever hands happen to sit on top of each other cannot be told
     * apart and are left alone; the rest are still worth correcting.
     */
    private boolean liveMode;
    /** After corrections land, the next photo is offered rather than forced: it can be skipped. */
    private boolean needsVerification;
    /** Set when a reading found nothing in several clocks, which means the grid is off. */
    private boolean gridSuspect;
    private boolean photoStale;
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
        title.setText("CALIBRAZIONE FOTO");
        title.setTextSize(18);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(title);
        Button close = new Button(this);
        close.setText("✕ Chiudi");
        close.setOnClickListener(v -> finish());
        titleRow.addView(close);

        // One button carries the whole procedure: it always says what to do next, and the
        // steps that need no decision (taking the photo, analysing it) chain by themselves.
        primaryButton = new Button(this);
        primaryButton.setTextSize(16);
        primaryButton.setPadding(8, 20, 8, 20);
        root.addView(primaryButton);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row2);
        poseButton = stepButton("POSA", v -> doPose());
        liveButton = stepButton("ORARIO", v -> useDisplayedTime());
        photoButton = stepButton("FOTO", v -> takePhoto());
        galleryButton = stepButton("GALLERIA", v -> pickPhoto());
        row2.addView(poseButton, weight());
        row2.addView(liveButton, weight());
        row2.addView(photoButton, weight());
        row2.addView(galleryButton, weight());

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row3);
        analyzeButton = stepButton("ANALIZZA", v -> analyze());
        resumeButton = stepButton("RIPRENDI", v -> resumeClock());
        applyButton = stepButton("APPLICA", v -> applyCorrections());
        row3.addView(analyzeButton, weight());
        row3.addView(resumeButton, weight());
        row3.addView(applyButton, weight());

        statusView = new TextView(this);
        statusView.setPadding(0, 8, 0, 4);
        statusView.setText("Collega l'orologio, poi POSA per la calibrazione piena, "
                + "oppure ORARIO per correggere l'ora che sta mostrando.");
        root.addView(statusView);


        FrameLayout imageArea = new FrameLayout(this);
        root.addView(imageArea, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f));
        tapView = new it.comi.a24client.calib.PhotoTapView(this);
        tapView.setOnTapsChanged((active, placed) -> runOnUiThread(this::updateTapStatus));
        imageArea.addView(tapView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayView = new ImageView(this);
        overlayView.setVisibility(View.GONE);
        overlayView.setBackgroundColor(Color.BLACK);
        overlayView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageArea.addView(overlayView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView listScroll = new ScrollView(this);
        root.addView(listScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f));
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listContainer);

        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTextColor(Color.GRAY);
        logView.setMaxLines(4);
        logView.setGravity(Gravity.BOTTOM);
        root.addView(logView);

        java.util.Arrays.fill(lastSeen, Double.NaN);
        java.util.Arrays.fill(errorBeforeCorrection, Double.NaN);
        setContentView(root);
        updateButtons();
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private Button stepButton(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(11);
        b.setPadding(4, 4, 4, 4);
        b.setOnClickListener(l);
        return b;
    }

    @Override
    protected void onResume() {
        super.onResume();
        session = new ClockSession(this, this::appendLog);
        link = session.link;
        App.getInstance().setMessageListener(message -> session.onMessage(message));
        updateButtons();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Keep listening while a sequence of FINETUNEs is running: dropping the listener
        // would lose the POS lines that tell us the slave has finished moving.
        if (!busy) {
            App.getInstance().setMessageListener(null);
        }
    }

    // === Step 1: pose ===

    private void doPose() {
        runTask("POSA", () -> {
            if (!session.ensure()) {
                setStatus("Nessuna connessione con l'orologio.");
                return;
            }
            secondPoseTried = false;
            liveMode = false;
            poseBNow = POSE_B;
            double[] applied = link.applyPose(POSE_A, POSE_B);
            if (applied == null) {
                setStatus("Posa non applicata: l'orologio non risponde.");
                return;
            }
            setStatus("Posa inviata, attendo che le lancette si fermino...");
            Thread.sleep(ClockLink.POSE_SETTLE_MS);
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus("Nessun GETPOS valido: riprova la posa.");
                return;
            }
            expectedPose = pos;
            List<String> diff = HandGeometry.checkPose(pos, applied, 0.05);
            boolean isCal = Math.abs(HandGeometry.wrap(applied[HandGeometry.handId(0, 0, 1)] - POSE_B)) < 0.01;
            String poseName = isCal ? String.format(Locale.US, "A=%.0f B=%.0f", POSE_A, POSE_B) : "SETZERO";
            if (!diff.isEmpty()) {
                appendLog(diff.size() + " lancette diverse dal previsto: uso i valori GETPOS. " + diff.get(0));
            }
            setStatus("Posa " + poseName + " confermata. Inquadra tutto il quadrante e scatta.");
            runOnUiThread(this::takePhoto);
        });
    }

    /**
     * Start from the clock as it stands, showing the time, with no pose at all.
     *
     * The measurement never needed the pose for its own sake: it needs to know where the
     * firmware believes each hand is, and GETPOS says that at any moment. What the pose buys
     * is that no two hands of a clock are in the same place, so they can be told apart. Here
     * many will be - that is how the digits are drawn - and those clocks are simply skipped.
     *
     * The one real hazard is the minute turning over between the reading and the photo, which
     * would move the hands and make every correction wrong. So the positions are read again
     * before the photo is used, and the photo is thrown away if anything has moved.
     */
    private void useDisplayedTime() {
        runTask("ORARIO", () -> {
            if (!session.ensure()) {
                setStatus("Nessuna connessione con l'orologio.");
                return;
            }
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus("Nessun GETPOS valido: riprova.");
                return;
            }
            expectedPose = pos;
            liveMode = true;
            secondPoseTried = false;
            poseBNow = POSE_B;
            setStatus("Uso l'orario mostrato adesso, senza toccare l'orologio. "
                    + "Le lancette sovrapposte si correggono insieme, quelle vicine ma non "
                    + "sovrapposte restano fuori. Scatta subito: se cambia il minuto la foto non vale.");
            runOnUiThread(this::takePhoto);
        });
    }

    // === Step 2: photo ===

    private void takePhoto() {
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            File file = new File(dir, "calib_" + System.currentTimeMillis() + ".jpg");
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_CAMERA);
        } catch (Exception e) {
            Log.e(TAG, "camera", e);
            toast("Fotocamera non disponibile: " + e.getMessage());
        }
    }

    private void pickPhoto() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        startActivityForResult(Intent.createChooser(intent, "Scegli una foto"), REQ_GALLERY);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            return;
        }
        Uri uri = requestCode == REQ_CAMERA ? cameraUri : (data == null ? null : data.getData());
        if (uri == null) {
            return;
        }
        new Thread(() -> {
            try {
                Bitmap bm = PhotoLoader.load(getContentResolver(), uri);
                runOnUiThread(() -> {
                    overlayView.setVisibility(View.GONE);
                    tapView.setVisibility(View.VISIBLE);
                    tapView.setBitmap(bm);
                    tapView.presetTaps();
                    corrections.clear();
                    photoStale = false;
                    needsVerification = false;
                    gridSuspect = false;
                    renderList();
                    setStatus("Cerco i mozzi d'angolo...");
                });
                // The panel inside the wooden frame does not move, so it gives the grid
                // whatever the hands are doing; the hands themselves are the fallback.
                CornerFinder.Result auto = liveMode
                        ? CornerFinder.findFromPanel(PhotoLoader.toGray(bm))
                        : CornerFinder.find(PhotoLoader.toGray(bm), POSE_A, poseBNow);
                runOnUiThread(() -> {
                    if (auto.ok()) {
                        tapView.setTaps(auto.corners);
                        setStatus(auto.note + ", analizzo...");
                        updateButtons();
                        analyze(true);
                    } else {
                        setStatus("Non trovo il riferimento (" + auto.note
                                + "): trascina i 4 mirini sugli orologi d'angolo, poi ANALIZZA.");
                        updateButtons();
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "load", e);
                runOnUiThread(() -> toast("Foto non leggibile: " + e.getMessage()));
            }
        }).start();
    }

    /** Only speaks up once the user starts moving the markers by hand. */
    private void updateTapStatus() {
        if (tapView.getBitmap() == null || !tapView.isUserEdited()) {
            updateButtons();
            return;
        }
        setStatus("Mirino " + tapView.activeName() + " spostato a mano. Premi ANALIZZA quando sei pronto.");
        updateButtons();
    }

    // === Step 3: analyse ===

    private void analyze() {
        analyze(false);
    }

    /**
     * @param automatic chained after a photo rather than asked for. An automatic run stands
     *                  down as soon as the user starts placing the markers themselves:
     *                  nothing is more annoying than the screen moving under your finger.
     */
    private void analyze(boolean automatic) {
        if (automatic && tapView.isUserEdited()) {
            return;
        }
        // A photo taken before the last corrections landed no longer shows where the hands
        // are: the buttons that would use it are disabled rather than refusing here.
        if (photoStale) {
            return;
        }
        double[][] taps = tapView.getTaps();
        Bitmap bm = tapView.getBitmap();
        if (taps == null || bm == null) {
            toast("Servono la foto e i 4 mozzi d'angolo.");
            return;
        }
        if (expectedPose == null) {
            toast("Prima premi POSA, oppure ORARIO: servono le posizioni logiche da GETPOS.");
            return;
        }
        runTask("ANALIZZA", () -> {
            // Running clock: the hands move on the minute, so a photo taken across that
            // boundary shows one time while GETPOS reports another, and every correction
            // would be wrong by the difference. Read the positions again and refuse the
            // photo rather than measure it against the wrong reference.
            if (liveMode && !confirmNothingMoved()) {
                return;
            }
            GrayImage gray = PhotoLoader.toGray(bm);
            CalibrationPipeline.Options opt = new CalibrationPipeline.Options();
            opt.detect.rOut = 0.38;
            opt.pitchRatio = 1.0;
            // The memory of where each hand was last seen is worth nothing on a running
            // clock: it is only valid until the minute turns, and it is the minute display
            // we are photographing.
            opt.seen = liveMode ? noneSeen() : lastSeen.clone();
            CalibrationPipeline.Result res = CalibrationPipeline.run(gray, taps, expectedPose, opt);
            lastResult = res;
            for (String line : res.log.toString().split("\n")) {
                appendLog(line);
            }
            int resolved = 0;
            if (awaitingSecondPhoto) {
                resolved = applyDisambiguation(res, opt.calib);
                awaitingSecondPhoto = false;
            }
            int oscillating = markOscillating(res);
            rememberPeaks(res);
            rememberPositions(res);
            Bitmap overlay = OverlayRenderer.render(res, opt.detect);
            corrections.clear();
            corrections.addAll(Calibrator.proposals(res.results));
            int ambiguous = 0;
            int blind = 0;
            for (Calibrator.HandResult r : res.results) {
                if (r.status == Calibrator.Status.AMBIGUOUS || r.status == Calibrator.Status.MISSING) {
                    ambiguous++;
                }
            }
            for (HandDetector.ClockDetection det : res.detections) {
                if (det.peaks.isEmpty()) {
                    blind++;
                }
            }
            final int blindClocks = blind;
            // Finding nothing at all in several clocks does not mean those clocks are
            // broken: it means the app is looking in the wrong places. The grid comes from
            // the hands themselves, and hands far out of place make neighbouring clocks
            // touch and merge, which throws it off.
            final boolean suspect = blind >= 4;
            final int flagged = ambiguous;
            final int settled = resolved;
            final int swinging = oscillating;
            runOnUiThread(() -> {
                gridSuspect = suspect;
                overlayView.setImageBitmap(overlay);
                boolean showPhoto = suspect || tapView.isUserEdited();
                overlayView.setVisibility(showPhoto ? View.GONE : View.VISIBLE);
                tapView.setVisibility(showPhoto ? View.VISIBLE : View.GONE);
                renderList();
                String message = Calibrator.summary(res.results);
                if (suspect) {
                    message = "Griglia poco affidabile: " + blindClocks + " orologi senza lancette trovate. "
                            + "Sistema i 4 mirini sugli orologi d'angolo e premi ANALIZZA. " + message;
                }
                if (swinging > 0) {
                    message += " - " + swinging + " lasciate come sono, oscillavano";
                }
                if (settled > 0) {
                    message += " - " + settled + " lancette riconosciute con la seconda posa";
                }
                if (flagged > 0) {
                    message += " - " + flagged / 2 + " orologi ancora ambigui";
                }
                setStatus(message);
                updateButtons();
            });
        });
    }

    /**
     * A hand whose error has flipped sign without shrinking after a correction is being
     * chased back and forth by the mechanism's own overshoot. Chasing it further only
     * wears the gears, so it is left where it is and said so.
     */
    private int markOscillating(CalibrationPipeline.Result res) {
        int count = 0;
        for (Calibrator.HandResult r : res.results) {
            double before = errorBeforeCorrection[r.id()];
            if (Double.isNaN(before) || Double.isNaN(r.error) || r.status == Calibrator.Status.OK) {
                continue;
            }
            boolean flipped = Math.signum(before) != Math.signum(r.error);
            boolean sameSize = Math.abs(r.error) > 0.5 * Math.abs(before);
            if (flipped && sameSize) {
                r.status = Calibrator.Status.OK;
                r.selected = false;
                r.command = null;
                r.note = String.format(java.util.Locale.US,
                        "oscilla fra %+.1f e %+.1f: la meccanica non fa passi cosi' piccoli, la lascio com'e'",
                        before, r.error);
                count++;
            }
        }
        return count;
    }

    /**
     * Where each hand was seen. The next photo matches its strokes to these positions
     * rather than to the nominal ones, so a hand that is far out of place cannot swap
     * identity with its neighbour on the same axis and collect a correction meant for it.
     */
    private void rememberPositions(CalibrationPipeline.Result res) {
        for (Calibrator.HandResult r : res.results) {
            if (!Double.isNaN(r.detected)) {
                lastSeen[r.id()] = r.detected;
            }
        }
    }

    /** Peak angles of every clock, so the next photo can tell which hand moved. */
    private void rememberPeaks(CalibrationPipeline.Result res) {
        peaksBeforeMove.clear();
        for (HandDetector.ClockDetection det : res.detections) {
            peaksBeforeMove.put(clockKey(det.col, det.row), anglesOf(det));
        }
    }

    private static int clockKey(int col, int row) {
        return row * HandGeometry.COLS + col;
    }

    private static double[] anglesOf(HandDetector.ClockDetection det) {
        double[] out = new double[det.peaks.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = det.peaks.get(i).angle;
        }
        return out;
    }

    /**
     * Re-read this photo knowing that hand B, and only hand B, has moved since the previous
     * one. Replaces the usual nearest-expected guess wherever the two readings agree on
     * which stroke stood still. Returns how many hands it settled.
     */
    private int applyDisambiguation(CalibrationPipeline.Result res, Calibrator.Config cfg) {
        double moved = HandGeometry.wrap(POSE_B_ALT - POSE_B);
        int settled = 0;
        for (HandDetector.ClockDetection det : res.detections) {
            double[] before = peaksBeforeMove.get(clockKey(det.col, det.row));
            double[] now = anglesOf(det);
            double[] exp = {expectedPose[HandGeometry.handId(det.col, det.row, 0)],
                    expectedPose[HandGeometry.handId(det.col, det.row, 1)]};
            List<Calibrator.HandResult> fresh;
            if (Disambiguator.collapsedOntoA(before, now, moved)) {
                // One stroke where there were two: B has landed on A. That is an answer, not
                // a failure, and both hands are measured from where they now both are.
                fresh = Calibrator.evaluateOverlapping(det, exp, cfg,
                        "le due lancette sono finite una sull'altra: la B stava "
                                + Math.round(moved) + " gradi dietro la A");
            } else {
                int handA = Disambiguator.handAIndex(before, now, moved);
                if (handA < 0) {
                    continue;   // leave this clock as the pipeline read it, memory and all
                }
                fresh = Calibrator.evaluateWithAssignment(det, exp, cfg, handA);
            }
            for (Calibrator.HandResult r : fresh) {
                for (int i = 0; i < res.results.size(); i++) {
                    if (res.results.get(i).id() == r.id()) {
                        res.results.set(i, r);
                        break;
                    }
                }
            }
            settled += 2;
        }
        return settled;
    }

    /**
     * Move hand B of every clock, leaving hand A where it is, so that the next photo says
     * which stroke is which. The clocks that could not be read stay unread until then.
     */
    private void unlockAmbiguous() {
        runTask("SBLOCCA", () -> {
            if (!session.ensure()) {
                setStatus("Nessuna connessione con l'orologio.");
                return;
            }
            double[] applied = link.applyPose(POSE_A, POSE_B_ALT);
            if (applied == null) {
                setStatus("Seconda posa non applicata.");
                return;
            }
            setStatus("Seconda posa inviata, attendo che le lancette si fermino...");
            Thread.sleep(ClockLink.POSE_SETTLE_MS);
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus("Nessun GETPOS valido dopo la seconda posa.");
                return;
            }
            expectedPose = pos;
            poseBNow = POSE_B_ALT;
            awaitingSecondPhoto = true;
            secondPoseTried = true;
            photoStale = true;
            corrections.clear();
            runOnUiThread(this::renderList);
            setStatus("Seconda posa applicata: si e' mossa solo la lancetta B, di "
                    + Math.round(POSE_B_ALT - POSE_B) + " gradi. Scatta la seconda foto.");
            runOnUiThread(this::takePhoto);
        });
    }

    // === Step 4: apply ===

    private void applyCorrections() {
        List<Calibrator.HandResult> todo = new ArrayList<>();
        for (Calibrator.HandResult r : corrections) {
            if (r.selected) {
                todo.add(r);
            }
        }
        if (todo.isEmpty()) {
            toast("Nessuna correzione selezionata.");
            return;
        }
        runTask("APPLICA", () -> {
            // Check the link before starting: taking the photo sends the app to the
            // background, and the Master often drops the telnet client meanwhile.
            if (!session.ensure()) {
                setStatus("Nessuna connessione con l'orologio: non applico nulla.");
                return;
            }
            int done = 0;
            for (Calibrator.HandResult r : todo) {
                setStatus(String.format(Locale.US, "Applico %d/%d: %s %+.2f deg",
                        done + 1, todo.size(), r.label(), r.delta));
                boolean ok = link.applyCorrection(r.col, r.row, r.hand, r.delta);
                errorBeforeCorrection[r.id()] = r.error;
                if (ok && !Double.isNaN(lastSeen[r.id()])) {
                    lastSeen[r.id()] = HandGeometry.norm360(
                            lastSeen[r.id()] + HandGeometry.appliedDelta(r.delta));
                }
                if (!ok) {
                    // Do not retry: the command may have reached the slave and only the
                    // reply was lost, and applying the same delta twice is worse than
                    // stopping. The photo is the only ground truth, so ask for a new one.
                    session.ensure();
                    setStatus("Correzione " + r.label() + " senza conferma dopo " + done
                            + " applicate. Rifai la foto e ANALIZZA prima di continuare.");
                    corrections.clear();
                    runOnUiThread(this::renderList);
                    return;
                }
                done++;
            }
            setStatus(done + (done == 1 ? " correzione applicata" : " correzioni applicate")
                    + ". Verifica con una foto, oppure riprendi l'orologio.");
            corrections.clear();
            needsVerification = true;
            photoStale = true;
            runOnUiThread(this::renderList);
        });
    }

    private void resumeClock() {
        runTask("RIPRENDI", () -> {
            if (!session.ensure()) {
                setStatus("Nessuna connessione con l'orologio.");
                return;
            }
            setStatus(link.resumeClock()
                    ? "Orologio ripartito con l'ora di rete."
                    : "SETNTP non confermato: controlla la connessione.");
        });
    }

    /** True when the clock still shows what it showed when the photo was set up. */
    private boolean confirmNothingMoved() throws Exception {
        if (!session.ensure()) {
            setStatus("Nessuna connessione: non posso controllare che l'ora non sia cambiata.");
            return false;
        }
        double[] now = link.requestPositions(6000);
        if (now == null) {
            setStatus("Nessun GETPOS valido: non posso controllare che l'ora non sia cambiata.");
            return false;
        }
        List<String> moved = HandGeometry.checkPose(now, expectedPose, 0.05);
        if (!moved.isEmpty()) {
            expectedPose = now;
            photoStale = true;
            runOnUiThread(this::updateButtons);
            setStatus("E' scattato il minuto durante la foto (" + moved.size()
                    + " lancette si sono mosse): premi ORARIO e rifai la foto.");
            return false;
        }
        return true;
    }

    // === list ===

    private void renderList() {
        listContainer.removeAllViews();
        if (lastResult == null) {
            updateButtons();
            return;
        }
        int big = 0;
        for (Calibrator.HandResult r : corrections) {
            if (r.status == Calibrator.Status.CONFIRM) {
                big++;
            }
        }
        if (big > 0) {
            listContainer.addView(header("Errori grandi, oltre 45 gradi: spuntali tu, non li applico da solo.",
                    OverlayRenderer.statusColor(Calibrator.Status.CONFIRM)));
        }
        for (Calibrator.HandResult r : corrections) {
            CheckBox cb = new CheckBox(this);
            cb.setChecked(r.selected);
            cb.setTextSize(13);
            boolean confirm = r.status == Calibrator.Status.CONFIRM;
            cb.setTextColor(OverlayRenderer.statusColor(r.status));
            cb.setText(String.format(Locale.US, "%s   errore %+.1f\u00b0   \u2192  sposta %+.2f\u00b0%s",
                    r.label(), r.error, r.delta, confirm ? "   (grande)" : ""));
            cb.setOnCheckedChangeListener((v, checked) -> {
                r.selected = checked;
                updateButtons();
            });
            listContainer.addView(cb);
        }
        List<Calibrator.HandResult> stuck = Calibrator.unreadable(lastResult.results);
        if (!stuck.isEmpty()) {
            listContainer.addView(header("Non misurabili in questa foto (" + stuck.size() / 2
                    + " orologi): prova la seconda posa, o una foto piu' frontale.",
                    OverlayRenderer.statusColor(Calibrator.Status.AMBIGUOUS)));
            for (Calibrator.HandResult r : stuck) {
                TextView tv = new TextView(this);
                tv.setTextSize(12);
                tv.setTextColor(OverlayRenderer.statusColor(r.status));
                tv.setText("   " + r.label() + " \u2014 " + (r.note.isEmpty() ? r.status.name().toLowerCase(Locale.US) : r.note));
                listContainer.addView(tv);
            }
        }
        if (corrections.isEmpty() && stuck.isEmpty()) {
            listContainer.addView(header("Tutte le lancette sono a posto.",
                    OverlayRenderer.statusColor(Calibrator.Status.OK)));
        }
        updateButtons();
    }

    private TextView header(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(color);
        tv.setPadding(0, 10, 0, 4);
        return tv;
    }

    // === plumbing ===

    private interface Task {
        void run() throws Exception;
    }

    private void runTask(String name, Task task) {
        if (busy) {
            toast("Attendi: " + name + " gia' in corso.");
            return;
        }
        busy = true;
        updateButtons();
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
                runOnUiThread(this::updateButtons);
            }
        }, "calib-" + name).start();
    }

    private void updateButtons() {
        runOnUiThread(() -> {
            boolean hasPhoto = tapView.getBitmap() != null && !photoStale;
            boolean hasTaps = tapView.getTaps() != null;
            poseButton.setEnabled(!busy);
            liveButton.setEnabled(!busy);
            photoButton.setEnabled(!busy);
            galleryButton.setEnabled(!busy);
            analyzeButton.setEnabled(hasPhoto && hasTaps && expectedPose != null && !busy);
            resumeButton.setEnabled(!busy);
            int selected = 0;
            for (Calibrator.HandResult r : corrections) {
                if (r.selected) {
                    selected++;
                }
            }
            primaryButton.setEnabled(!busy);
            applyButton.setEnabled(selected > 0 && !busy && !photoStale);
            applyButton.setText(selected > 0 ? "APPLICA " + selected : "APPLICA");
            if (expectedPose == null) {
                primary("1  METTI L'OROLOGIO IN POSA", this::doPose);
            } else if (needsVerification) {
                primary("VERIFICA  \u2014  SCATTA UN'ALTRA FOTO", this::takePhoto);
            } else if (!hasPhoto) {
                primary("2  SCATTA LA FOTO", this::takePhoto);
            } else if (gridSuspect) {
                primary("SISTEMA I 4 MIRINI, POI ANALIZZA", () -> analyze(false));
            } else if (lastResult == null || !hasTaps) {
                primary("3  ANALIZZA LA FOTO", this::analyze);
            } else if (stuckClocks() > 0) {
                // Before applying anything: while a clock's two hands cannot be told apart,
                // a correction on it may be computed from the wrong stroke.
                int stuck = stuckClocks();
                primary("SBLOCCA " + stuck + (stuck == 1 ? " OROLOGIO" : " OROLOGI") + "  (seconda posa + foto)",
                        this::unlockAmbiguous);
            } else if (selected > 0 && !photoStale) {
                primary("APPLICA " + selected + (selected == 1 ? " CORREZIONE" : " CORREZIONI"), this::applyCorrections);
            } else if (liveMode) {
                // Nothing to resume: the clock was never taken off the time it was showing.
                primary("FINE", this::finish);
            } else {
                primary("FINE  \u2014  RIPRENDI L'OROLOGIO", this::resumeClock);
            }
        });
    }

    private void primary(String label, Runnable action) {
        primaryButton.setText(label);
        primaryButton.setOnClickListener(v -> action.run());
    }

    /** Clocks the photo could not resolve, which a second pose may rescue. */
    private int stuckClocks() {
        if (lastResult == null || awaitingSecondPhoto || secondPoseTried || liveMode) {
            // In live mode the second pose is not on offer: it would drive the clock out of
            // the time it is showing, which is the whole point of working this way.
            return 0;
        }
        // Anything the photo could not settle on its own: strokes that cannot be told
        // apart, hands not found, and hands so far out that the pairing is in doubt.
        java.util.Set<Integer> clocks = new java.util.HashSet<>();
        for (Calibrator.HandResult r : lastResult.results) {
            if (r.status == Calibrator.Status.AMBIGUOUS || r.status == Calibrator.Status.MISSING
                    || r.status == Calibrator.Status.CONFIRM) {
                clocks.add(r.row * HandGeometry.COLS + r.col);
            }
        }
        return clocks.size();
    }

    /** No memory of earlier readings: every hand judged against where it should be. */
    private static double[] noneSeen() {
        double[] seen = new double[HandGeometry.HAND_COUNT];
        java.util.Arrays.fill(seen, Double.NaN);
        return seen;
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText(text));
        appendLog(text);
    }

    private void appendLog(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Log.d(TAG, text);
        runOnUiThread(() -> {
            CharSequence old = logView.getText();
            String[] lines = (old + "\n" + text).split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, lines.length - 4); i < lines.length; i++) {
                sb.append(sb.length() > 0 ? "\n" : "").append(lines[i]);
            }
            logView.setText(sb.toString());
        });
    }

    private void toast(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }
}
