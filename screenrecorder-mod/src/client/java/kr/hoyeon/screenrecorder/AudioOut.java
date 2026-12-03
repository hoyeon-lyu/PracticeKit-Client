package kr.hoyeon.screenrecorder;

/** Where recorded sound goes: 16-bit little-endian PCM. */
interface AudioOut {
	void audio(byte[] pcm, int len);
}
