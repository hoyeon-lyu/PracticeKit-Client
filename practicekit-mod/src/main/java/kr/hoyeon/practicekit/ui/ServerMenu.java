package kr.hoyeon.practicekit.ui;

/**
 * 2.3: a PracticeKit menu (kit select/editor, /pk pages, the text prompt) where the server decides what every click
 * does. The client doesn't guess the result of a click in one of these (MultiPlayerGameModeMixin): with /ping set
 * high its guess - vanilla chest behaviour - stayed on screen for the whole round trip and the next clicks were made
 * on items that weren't really there, which jumbled the menu. Now the click goes out and the screen shows what the
 * server answers.
 */
public interface ServerMenu {
}
