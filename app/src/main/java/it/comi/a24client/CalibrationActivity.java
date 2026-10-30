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
    /**
     * The pose: the digits 0808. The digits 0 and 8 are the only ones that never put a
     * clock's two hands on top of each other, so every hand can be measured, and every
     * hand sits at an angle it uses in service rather than at an arbitrary one.
     */
    private static final String POSE_DIGITS = "0808";
    /**
     * Second pose, offered only when a clock comes out ambiguous. It cannot be made of
     * digits: only 0 and 8 keep every clock's hands apart, and they differ in the middle
     * row alone, so the best four digits leave 16 clocks of 24 unresolved. It cannot be
     * (0, 180) either, because the middle row of a 0 is already there and would not move.
     * SETCAL=0,225 does it: 0 and 225 are both angles the hands use in service (225 is
     * where a blank cell parks them), every clock's two hands end 135 degrees apart, and
     * from any cell of a 0 or an 8 the two hands move by amounts at least 45 degrees
     * apart, which is what tells them apart: see {@link it.comi.a24client.calib.Disambiguator}.
     */
    private static final double SECOND_A = 0.0;
    private static final double SECOND_B = 225.0;

    private ClockSession session;
    private ClockLink link;
    private it.comi.a24client.calib.PhotoTapView tapView;
    private ImageView overlayView;
    private TextView statusView;
    private TextView logView;
    private LinearLayout listContainer;
    private Button primaryButton, poseButton, liveButton, photoButton, galleryButton, analyzeButton, applyButton, resumeButton;
    private Uri cameraUri;

    private double[] expectedPose;                 // from GETPOS after the pose command
    /** The positions the second pose started from, so each hand's commanded shift is known. */
    private double[] poseBeforeSecond;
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
        title.setText(L.t("CALIBRAZIONE FOTO", "PHOTO CALIBRATION"));
        title.setTextSize(18);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(title);
        Button close = new Button(this);
        close.setText(L.t("✕ Chiudi", "✕ Close"));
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
        statusView.setText(L.t(
                "Collega l'orologio, poi POSA per la calibrazione piena, "
                        + "oppure ORARIO per correggere l'ora che sta mostrando.",
                "Connect the clock, then POSA for the full calibration, "
                        + "or ORARIO to correct the time it is showing."));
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
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            secondPoseTried = false;
            liveMode = false;
            String digits = link.applyNumberPose(POSE_DIGITS);
            if (digits == null) {
                setStatus(L.t("Posa non applicata: l'orologio non risponde.", "Pose not applied: the clock is not answering."));
                return;
            }
            double[] applied = HandGeometry.timePose(digits);
            setStatus(L.t("Posa inviata, attendo che le lancette si fermino...", "Pose sent, waiting for the hands to settle..."));
            Thread.sleep(ClockLink.POSE_SETTLE_MS);
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus(L.t("Nessun GETPOS valido: riprova la posa.", "No valid GETPOS: try the pose again."));
                return;
            }
            expectedPose = pos;
            List<String> diff = HandGeometry.checkPose(pos, applied, 0.05);
            String poseName = digits.equals(POSE_DIGITS) ? digits
                    : L.f("%s (SETZERO: il firmware non conosce SETNUM)", "%s (SETZERO: the firmware does not know SETNUM)", digits);
            if (!diff.isEmpty()) {
                appendLog(diff.size() + " lancette diverse dal previsto: uso i valori GETPOS. " + diff.get(0));
            }
            setStatus(L.f("Posa %s confermata. Inquadra tutto il quadrante e scatta.",
                    "Pose %s confirmed. Get the whole face in the frame and shoot.", poseName));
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
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus(L.t("Nessun GETPOS valido: riprova.", "No valid GETPOS: try again."));
                return;
            }
            expectedPose = pos;
            liveMode = true;
            secondPoseTried = false;
            setStatus(L.t(
                    "Uso l'orario mostrato adesso, senza toccare l'orologio. "
                            + "Le lancette sovrapposte restano ferme: l'errore potrebbe essere di una sola "
                            + "e non si saprebbe quale. Scatta subito: se cambia il minuto la foto non vale.",
                    "Using the time on show, without touching the clock. Hands that sit on top of each "
                            + "other are left alone: the error could be one hand's and there is no telling "
                            + "which. Shoot now: if the minute turns, the photo is no good."));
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
            toast(L.t("Fotocamera non disponibile: ", "Camera not available: ") + e.getMessage());
        }
    }

    private void pickPhoto() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        startActivityForResult(Intent.createChooser(intent, L.t("Scegli una foto", "Pick a photo")), REQ_GALLERY);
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
                    setStatus(L.t("Cerco i mozzi d'angolo...", "Looking for the corner hubs..."));
                });
                // The panel inside the wooden frame does not move, so it gives the grid
                // whatever the hands are doing; the hands themselves are the fallback.
                CornerFinder.Result auto = liveMode
                        ? CornerFinder.findFromPanel(PhotoLoader.toGray(bm))
                        : CornerFinder.find(PhotoLoader.toGray(bm),
                                expectedPose != null ? expectedPose : HandGeometry.timePose(POSE_DIGITS));
                runOnUiThread(() -> {
                    if (auto.ok()) {
                        tapView.setTaps(auto.corners);
                        setStatus(auto.note + L.t(", analizzo...", ", analysing..."));
                        updateButtons();
                        analyze(true);
                    } else {
                        setStatus(L.t("Non trovo il riferimento (", "No reference found (") + auto.note
                                + L.t("): trascina i 4 mirini sugli orologi d'angolo, poi ANALIZZA.",
                                "): drag the 4 markers onto the corner clocks, then ANALIZZA."));
                        updateButtons();
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "load", e);
                runOnUiThread(() -> toast(L.t("Foto non leggibile: ", "Photo cannot be read: ") + e.getMessage()));
            }
        }).start();
    }

    /** Only speaks up once the user starts moving the markers by hand. */
    private void updateTapStatus() {
        if (tapView.getBitmap() == null || !tapView.isUserEdited()) {
            updateButtons();
            return;
        }
        setStatus(L.f("Mirino %s spostato a mano. Premi ANALIZZA quando sei pronto.",
                "Marker %s moved by hand. Press ANALIZZA when you are ready.", tapView.activeName()));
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
            toast(L.t("Servono la foto e i 4 mozzi d'angolo.", "The photo and the 4 corner hubs are both needed."));
            return;
        }
        if (expectedPose == null) {
            toast(L.t("Prima premi POSA, oppure ORARIO: servono le posizioni logiche da GETPOS.", "Press POSA or ORARIO first: the logical positions from GETPOS are needed."));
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
            int overlapping = 0;
            int blind = 0;
            for (Calibrator.HandResult r : res.results) {
                if (r.status == Calibrator.Status.AMBIGUOUS || r.status == Calibrator.Status.MISSING) {
                    ambiguous++;
                } else if (r.status == Calibrator.Status.OVERLAP) {
                    overlapping++;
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
            final int leftAlone = overlapping;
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
                    message = L.f("Griglia poco affidabile: %d orologi senza lancette trovate. "
                                    + "Sistema i 4 mirini sugli orologi d'angolo e premi ANALIZZA. ",
                            "Grid looks wrong: %d clocks with no hands found. "
                                    + "Put the 4 markers on the corner clocks and press ANALIZZA. ",
                            blindClocks) + message;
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
                if (leftAlone > 0) {
                    message += L.f(" - %d orologi con le lancette sovrapposte lasciati fermi",
                            " - %d clocks with overlapping hands left alone", leftAlone / 2);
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
                        L.t("oscilla fra %+.1f e %+.1f: la meccanica non fa passi cosi' piccoli, la lascio com'e'",
                                "swinging between %+.1f and %+.1f: the mechanism cannot step that finely, leaving it alone"),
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
     * Re-read this photo knowing how far each hand was commanded to move since the previous
     * one, which differs between the two hands of every clock. Replaces the usual
     * nearest-expected guess wherever the two readings agree on which stroke is which.
     * Returns how many hands it settled.
     */
    private int applyDisambiguation(CalibrationPipeline.Result res, Calibrator.Config cfg) {
        int settled = 0;
        for (HandDetector.ClockDetection det : res.detections) {
            double[] before = peaksBeforeMove.get(clockKey(det.col, det.row));
            double[] now = anglesOf(det);
            int idA = HandGeometry.handId(det.col, det.row, 0);
            int idB = HandGeometry.handId(det.col, det.row, 1);
            double[] exp = {expectedPose[idA], expectedPose[idB]};
            double shiftA = HandGeometry.wrap(expectedPose[idA] - poseBeforeSecond[idA]);
            double shiftB = HandGeometry.wrap(expectedPose[idB] - poseBeforeSecond[idB]);
            List<Calibrator.HandResult> fresh;
            if (Disambiguator.collapsedOntoA(before, now, shiftA, shiftB)) {
                // One stroke where there were two: the moves have put one hand on the
                // other. That is an answer, not a failure: it names both earlier strokes,
                // and both hands are measured from where they now both are.
                fresh = Calibrator.evaluateOverlapping(det, exp, cfg,
                        L.t("le due lancette sono finite una sull'altra: le due mosse dicono quale e' quale",
                                "the two hands ended up on top of each other: the two moves say which is which"));
            } else {
                int handA = Disambiguator.handAIndex(before, now, shiftA, shiftB);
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
     * Move the two hands of every clock by different, known amounts, so that the next photo
     * says which stroke is which. The clocks that could not be read stay unread until then.
     */
    private void unlockAmbiguous() {
        runTask("SBLOCCA", () -> {
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            double[] from = expectedPose;
            double[] applied = link.applyPose(SECOND_A, SECOND_B);
            if (applied == null) {
                setStatus(L.t("Seconda posa non applicata.", "Second pose not applied."));
                return;
            }
            setStatus(L.t("Seconda posa inviata, attendo che le lancette si fermino...", "Second pose sent, waiting for the hands to settle..."));
            Thread.sleep(ClockLink.POSE_SETTLE_MS);
            double[] pos = link.requestPositions(6000);
            if (pos == null) {
                setStatus(L.t("Nessun GETPOS valido dopo la seconda posa.", "No valid GETPOS after the second pose."));
                return;
            }
            poseBeforeSecond = from;
            expectedPose = pos;
            // The memory of where each hand was seen travels with the hand.
            for (int id = 0; id < HandGeometry.HAND_COUNT; id++) {
                if (!Double.isNaN(lastSeen[id])) {
                    lastSeen[id] = HandGeometry.norm360(lastSeen[id] + HandGeometry.wrap(pos[id] - from[id]));
                }
            }
            awaitingSecondPhoto = true;
            secondPoseTried = true;
            photoStale = true;
            corrections.clear();
            runOnUiThread(this::renderList);
            setStatus(L.t("Seconda posa applicata: le due lancette di ogni orologio si sono mosse di "
                            + "quantita' diverse e note. Scatta la seconda foto.",
                    "Second pose applied: the two hands of every clock have moved by different, "
                            + "known amounts. Take the second photo."));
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
            toast(L.t("Nessuna correzione selezionata.", "No correction ticked."));
            return;
        }
        runTask("APPLICA", () -> {
            // Check the link before starting: taking the photo sends the app to the
            // background, and the Master often drops the telnet client meanwhile.
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio: non applico nulla.", "No connection to the clock: nothing applied."));
                return;
            }
            int done = 0;
            for (Calibrator.HandResult r : todo) {
                setStatus(L.f("Applico %d/%d: %s %+.2f gradi", "Applying %d/%d: %s %+.2f deg",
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
                    setStatus(L.f("Correzione %s senza conferma dopo %d applicate. "
                                    + "Rifai la foto e ANALIZZA prima di continuare.",
                            "Correction %s went unconfirmed after %d applied. "
                                    + "Take the photo again and ANALIZZA before going on.",
                            r.label(), done));
                    corrections.clear();
                    runOnUiThread(this::renderList);
                    return;
                }
                done++;
            }
            setStatus(L.f(done == 1 ? "%d correzione applicata. Verifica con una foto, oppure riprendi l'orologio."
                            : "%d correzioni applicate. Verifica con una foto, oppure riprendi l'orologio.",
                    done == 1 ? "%d correction applied. Check with a photo, or restart the clock."
                            : "%d corrections applied. Check with a photo, or restart the clock.", done));
            corrections.clear();
            needsVerification = true;
            photoStale = true;
            runOnUiThread(this::renderList);
        });
    }

    private void resumeClock() {
        runTask("RIPRENDI", () -> {
            if (!session.ensure()) {
                setStatus(L.t("Nessuna connessione con l'orologio.", "No connection to the clock."));
                return;
            }
            setStatus(link.resumeClock()
                    ? L.t("Orologio ripartito con l'ora di rete.", "Clock restarted on network time.")
                    : L.t("SETNTP non confermato: controlla la connessione.", "SETNTP not confirmed: check the connection."));
        });
    }

    /** True when the clock still shows what it showed when the photo was set up. */
    private boolean confirmNothingMoved() throws Exception {
        if (!session.ensure()) {
            setStatus(L.t("Nessuna connessione: non posso controllare che l'ora non sia cambiata.", "No connection: cannot check the time has not changed."));
            return false;
        }
        double[] now = link.requestPositions(6000);
        if (now == null) {
            setStatus(L.t("Nessun GETPOS valido: non posso controllare che l'ora non sia cambiata.", "No valid GETPOS: cannot check the time has not changed."));
            return false;
        }
        List<String> moved = HandGeometry.checkPose(now, expectedPose, 0.05);
        if (!moved.isEmpty()) {
            expectedPose = now;
            photoStale = true;
            runOnUiThread(this::updateButtons);
            setStatus(L.f("E' scattato il minuto durante la foto (%d lancette si sono mosse): "
                            + "premi ORARIO e rifai la foto.",
                    "The minute turned while you were shooting (%d hands moved): press ORARIO and shoot again.",
                    moved.size()));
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
            listContainer.addView(header(L.t("Errori grandi, oltre 45 gradi: spuntali tu, non li applico da solo.",
                    "Errors past 45 degrees: tick these yourself, they are not applied on their own."),
                    OverlayRenderer.statusColor(Calibrator.Status.CONFIRM)));
        }
        for (Calibrator.HandResult r : corrections) {
            CheckBox cb = new CheckBox(this);
            cb.setChecked(r.selected);
            cb.setTextSize(13);
            boolean confirm = r.status == Calibrator.Status.CONFIRM;
            cb.setTextColor(OverlayRenderer.statusColor(r.status));
            cb.setText(L.f("%s   errore %+.1f\u00b0   \u2192  sposta %+.2f\u00b0%s",
                    "%s   error %+.1f\u00b0   \u2192  move %+.2f\u00b0%s",
                    r.label(), r.error, r.delta, confirm ? L.t("   (grande)", "   (large)") : ""));
            cb.setOnCheckedChangeListener((v, checked) -> {
                r.selected = checked;
                updateButtons();
            });
            listContainer.addView(cb);
        }
        List<Calibrator.HandResult> stuck = Calibrator.unreadable(lastResult.results);
        if (!stuck.isEmpty()) {
            // On a running clock the second pose is not on offer: what this photo could not
            // settle gets settled by POSA, or by ORARIO again once the minute has moved
            // the hands apart.
            listContainer.addView(header(liveMode
                    ? L.f("Lasciati fermi in questa foto (%d orologi): lancette sovrapposte o non "
                                    + "distinguibili. Si correggono con POSA, o con ORARIO a un altro minuto.",
                            "Left alone in this photo (%d clocks): hands overlapping or not told apart. "
                                    + "POSA corrects them, or ORARIO again at another minute.",
                            stuck.size() / 2)
                    : L.f("Non misurabili in questa foto (%d orologi): prova la seconda posa, o una foto piu' frontale.",
                            "Not measurable in this photo (%d clocks): try the second pose, or a squarer photo.",
                            stuck.size() / 2),
                    OverlayRenderer.statusColor(Calibrator.Status.AMBIGUOUS)));
            for (Calibrator.HandResult r : stuck) {
                TextView tv = new TextView(this);
                tv.setTextSize(12);
                tv.setTextColor(OverlayRenderer.statusColor(r.status));
                tv.setText("   " + r.label() + " \u2014 " + (r.note.isEmpty() ? r.status.text() : r.note));
                listContainer.addView(tv);
            }
        }
        if (corrections.isEmpty() && stuck.isEmpty()) {
            listContainer.addView(header(L.t("Tutte le lancette sono a posto.", "Every hand is where it should be."),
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
            toast(L.f("Attendi: %s gia' in corso.", "Wait: %s is already running.", name));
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
                setStatus(name + L.t(" fallito: ", " failed: ") + e);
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
            applyButton.setText(selected > 0 ? L.t("APPLICA ", "APPLY ") + selected : L.t("APPLICA", "APPLY"));
            if (expectedPose == null) {
                primary(L.t("1  METTI L'OROLOGIO IN POSA", "1  PUT THE CLOCK IN POSE"), this::doPose);
            } else if (needsVerification) {
                primary(L.t("VERIFICA  \u2014  SCATTA UN'ALTRA FOTO", "CHECK  \u2014  TAKE ANOTHER PHOTO"), this::takePhoto);
            } else if (!hasPhoto) {
                primary(L.t("2  SCATTA LA FOTO", "2  TAKE THE PHOTO"), this::takePhoto);
            } else if (gridSuspect) {
                primary(L.t("SISTEMA I 4 MIRINI, POI ANALIZZA", "PLACE THE 4 MARKERS, THEN ANALYSE"), () -> analyze(false));
            } else if (lastResult == null || !hasTaps) {
                primary(L.t("3  ANALIZZA LA FOTO", "3  ANALYSE THE PHOTO"), this::analyze);
            } else if (stuckClocks() > 0) {
                // Before applying anything: while a clock's two hands cannot be told apart,
                // a correction on it may be computed from the wrong stroke.
                int stuck = stuckClocks();
                primary(L.f(stuck == 1 ? "SBLOCCA %d OROLOGIO  (seconda posa + foto)"
                                : "SBLOCCA %d OROLOGI  (seconda posa + foto)",
                        stuck == 1 ? "UNSTICK %d CLOCK  (second pose + photo)"
                                : "UNSTICK %d CLOCKS  (second pose + photo)", stuck),
                        this::unlockAmbiguous);
            } else if (selected > 0 && !photoStale) {
                primary(L.f(selected == 1 ? "APPLICA %d CORREZIONE" : "APPLICA %d CORREZIONI",
                        selected == 1 ? "APPLY %d CORRECTION" : "APPLY %d CORRECTIONS", selected),
                        this::applyCorrections);
            } else if (liveMode) {
                // Nothing to resume: the clock was never taken off the time it was showing.
                primary(L.t("FINE", "DONE"), this::finish);
            } else {
                primary(L.t("FINE  \u2014  RIPRENDI L'OROLOGIO", "DONE  \u2014  RESTART THE CLOCK"), this::resumeClock);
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
                    || r.status == Calibrator.Status.OVERLAP || r.status == Calibrator.Status.CONFIRM) {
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
