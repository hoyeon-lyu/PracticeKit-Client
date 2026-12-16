package kr.hoyeon.live2dhud;

import java.util.Random;

/**
 * The idle motion: breathing, a slow head sway, hair and hoodie cords that lag behind the head and move in a light
 * breeze, blinking at random intervals, and the mouth opening with the voice level. All angles in degrees, distances
 * in canvas units (the studio's canvas, about 1000 x 1330 for a full figure).
 */
final class Motion {
	private final Random random = new Random();
	private double time;
	private double nextBlink = 2;
	private double blinkStart = -10;
	private boolean doubleBlink;

	// head
	float headAngle, headLastAngle, headVelocity;
	float breath; // -1 .. 1
	float bodyLift; // canvas units, up is negative

	// hair and cords: one spring each (angle, angular speed)
	private float[] springAngle = new float[0], springSpeed = new float[0];

	float blink; // 0 open .. 1 closed
	float mouthOpen; // 0 .. 1

	void reset(int springs) {
		springAngle = new float[springs];
		springSpeed = new float[springs];
	}

	float spring(int i) {
		return i < springAngle.length ? springAngle[i] : 0;
	}

	/**
	 * Advances by dt seconds; talk is the voice level 0 .. 1, head an extra head tilt in degrees (the webcam) and
	 * idle how much of the idle sway to keep (less while the webcam moves the head).
	 */
	void step(double dt, float talk, float[] swing, float head, float idle) {
		dt = Math.min(dt, 0.1);
		time += dt;
		double t = time;
		breath = (float) Math.sin(t * 2 * Math.PI / 3.8);
		bodyLift = -3.0F * breath;
		headLastAngle = headAngle;
		headAngle = idle * (float) (1.4 * Math.sin(t * 2 * Math.PI / 7.3) + 0.5 * Math.sin(t * 2 * Math.PI / 3.1 + 1.0)) + head;
		headVelocity = dt > 0 ? (float) ((headAngle - headLastAngle) / dt) : 0;

		// springs pulled back against the head's turning, plus a breeze
		for (int i = 0; i < springAngle.length; i++) {
			float amp = i < swing.length ? swing[i] : 1;
			float breeze = (float) (Math.sin(t * 1.7 + i * 0.9) * 0.6 + Math.sin(t * 0.63 + i * 2.1) * 0.4) * amp * 0.5F;
			float target = -headVelocity * 0.25F * amp + breeze;
			float accel = 55F * (target - springAngle[i]) - 7F * springSpeed[i];
			springSpeed[i] += (float) (accel * dt);
			springAngle[i] += (float) (springSpeed[i] * dt);
		}

		// blinking
		if (t >= nextBlink) {
			blinkStart = t;
			doubleBlink = random.nextFloat() < 0.15F;
			nextBlink = t + 2.2 + random.nextFloat() * 4.0 + (doubleBlink ? 0.35 : 0);
		}
		double b = t - blinkStart;
		blink = (float) blinkCurve(b);
		if (doubleBlink && b > 0.25) blink = Math.max(blink, (float) blinkCurve(b - 0.25));

		// mouth: opens fast, closes a little slower
		float rate = talk > mouthOpen ? 22F : 12F;
		mouthOpen += (float) ((talk - mouthOpen) * Math.min(1, rate * dt));
		if (mouthOpen < 0.01F) mouthOpen = 0;
	}

	private static double blinkCurve(double s) {
		if (s < 0) return 0;
		if (s < 0.06) return s / 0.06; // closing
		if (s < 0.10) return 1; // closed
		if (s < 0.19) return 1 - (s - 0.10) / 0.09; // opening
		return 0;
	}
}
