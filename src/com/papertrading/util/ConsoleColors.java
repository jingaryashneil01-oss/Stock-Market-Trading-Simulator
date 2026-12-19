package com.papertrading.util;

/**
 * NEW: Centralizes ANSI escape codes so every class colors its console
 * headings consistently instead of hand-rolling escape sequences everywhere.
 * Most modern terminals render these (Linux/Mac Terminal, Windows Terminal,
 * IntelliJ/Eclipse's run console); a bare old-style cmd.exe window may show
 * the raw escape codes instead of colored text - that's a terminal
 * limitation, not a bug in this class.
 */
public class ConsoleColors {
    public static final String RESET = "\u001B[0m";
    public static final String BOLD = "\u001B[1m";

    public static final String RED = "\u001B[31m";
    public static final String GREEN = "\u001B[32m";
    public static final String YELLOW = "\u001B[33m";
    public static final String BLUE = "\u001B[34m";
    public static final String PURPLE = "\u001B[35m";
    public static final String CYAN = "\u001B[36m";

    // Semantic helpers so call sites read by intent, not by raw color code.
    public static String admin(String text) { return BOLD + PURPLE + text + RESET; }
    public static String user(String text) { return BOLD + CYAN + text + RESET; }
    public static String success(String text) { return BOLD + GREEN + text + RESET; }
    public static String warn(String text) { return BOLD + YELLOW + text + RESET; }
    public static String info(String text) { return BOLD + BLUE + text + RESET; }
}