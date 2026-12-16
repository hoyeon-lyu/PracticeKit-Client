package kr.hoyeon.live2dhud.cam;

import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.FaceDetectorYN;
import org.opencv.videoio.VideoCapture;
import org.opencv.videoio.Videoio;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Reads the webcam and finds the face (OpenCV's YuNet detector: a box and five points - eyes, nose tip, mouth
 * corners). Loaded by its own class loader together with the downloaded OpenCV jar, so it talks to the mod only
 * through JDK types: it writes {roll, yaw, pitch, x, y, seen} into the shared array, as the camera sees them
 * (not mirrored).
 * <ul>
 * <li>roll: angle of the eye line in degrees</li>
 * <li>yaw: nose tip left/right of the eyes' middle, in eye distances</li>
 * <li>pitch: nose tip height between eyes and mouth (about 0.55 looking straight)</li>
 * <li>x, y: face centre in the picture, -1 .. 1</li>
 * <li>seen: 1 while a face is found, 0 otherwise</li>
 * </ul>
 */
public final class FaceTracker implements Runnable {
	private final int camera;
	private final String model;
	private final float[] out;
	private final AtomicBoolean running;
	private final Consumer<String> status;

	public FaceTracker(int camera, String model, float[] out, AtomicBoolean running, Consumer<String> status) {
		this.camera = camera;
		this.model = model;
		this.out = out;
		this.running = running;
		this.status = status;
	}

	/** Loads OpenCV's native library (once per class loader). */
	public static void loadNative() {
		nu.pattern.OpenCV.loadLocally();
	}

	@Override
	public void run() {
		VideoCapture cap = null;
		try {
			status.accept("opening");
			// macOS asks for camera permission on the first try and fails it: keep trying for a while
			for (int attempt = 0; attempt < 20 && running.get(); attempt++) {
				cap = new VideoCapture(camera, Videoio.CAP_ANY);
				if (cap.isOpened()) break;
				cap.release();
				cap = null;
				Thread.sleep(1500);
			}
			if (cap == null) {
				status.accept("no_camera");
				return;
			}
			cap.set(Videoio.CAP_PROP_FRAME_WIDTH, 640);
			cap.set(Videoio.CAP_PROP_FRAME_HEIGHT, 480);
			Mat frame = new Mat(), small = new Mat(), faces = new Mat();
			FaceDetectorYN detector = null;
			int dw = 0, dh = 0;
			float[] v = new float[15];
			int misses = 0;
			status.accept("running");
			while (running.get()) {
				long start = System.nanoTime();
				if (!cap.read(frame) || frame.empty()) {
					if (++misses > 100) {
						status.accept("no_frames");
						return;
					}
					Thread.sleep(30);
					continue;
				}
				misses = 0;
				// detect on a picture about 320 wide
				double k = 320.0 / frame.cols();
				int w = (int) Math.round(frame.cols() * k), h = (int) Math.round(frame.rows() * k);
				Imgproc.resize(frame, small, new Size(w, h));
				if (detector == null || w != dw || h != dh) {
					detector = FaceDetectorYN.create(model, "", new Size(w, h), 0.6F, 0.3F, 1);
					dw = w;
					dh = h;
				}
				detector.detect(small, faces);
				int best = -1;
				float bestArea = 0;
				for (int i = 0; i < faces.rows(); i++) {
					faces.get(i, 0, v);
					if (v[2] * v[3] > bestArea) {
						bestArea = v[2] * v[3];
						best = i;
					}
				}
				synchronized (out) {
					if (best < 0) {
						out[5] = 0;
					} else {
						faces.get(best, 0, v);
						float rex = v[4], rey = v[5], lex = v[6], ley = v[7], nx = v[8], ny = v[9];
						float my = (v[11] + v[13]) / 2, ey = (rey + ley) / 2, ex = (rex + lex) / 2;
						float ed = (float) Math.hypot(lex - rex, ley - rey);
						if (ed > 1 && my - ey > 1) {
							out[0] = (float) Math.toDegrees(Math.atan2(ley - rey, lex - rex));
							out[1] = (nx - ex) / ed;
							out[2] = (ny - ey) / (my - ey);
							out[3] = (v[0] + v[2] / 2) / w * 2 - 1;
							out[4] = (v[1] + v[3] / 2) / h * 2 - 1;
							out[5] = 1;
						}
					}
				}
				// about 30 checks a second at most
				long sleep = 33 - (System.nanoTime() - start) / 1_000_000;
				if (sleep > 0) Thread.sleep(sleep);
			}
		} catch (InterruptedException ignored) {
		} catch (Throwable t) {
			status.accept("error:" + t);
		} finally {
			if (cap != null) cap.release();
			synchronized (out) {
				out[5] = 0;
			}
			if (running.get()) running.set(false);
		}
	}
}
