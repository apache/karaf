/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.karaf.shell.impl.console;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.felix.gogo.jline.Builtin;
import org.apache.felix.gogo.jline.Posix;
import org.apache.felix.gogo.jline.Shell;
import org.apache.felix.service.command.CommandProcessor;
import org.apache.felix.service.command.CommandSession;
import org.apache.felix.service.command.Process;
import org.jline.builtins.Less;
import org.jline.builtins.Options;
import org.jline.builtins.Source;
import org.jline.builtins.Source.PathSource;
import org.jline.builtins.Source.URLSource;
import org.jline.terminal.Terminal;

/**
 * Gogo's file built-ins ({@code cat}, {@code grep}, {@code ls}, {@code tac}...) open any file, directory or URL given
 * as argument, with the permissions of the Karaf process, and the {@code less} pager opens more files from its prompt.
 * These subclasses pass each of them to a {@link Check} before it is opened. Standard input isn't checked, so piping
 * the output of a command into {@code grep}, {@code less} or {@code wc} keeps working for every user.
 */
final class FileAccessGuard {

    /**
     * Checks that the current user can access a file, directory or URL.
     */
    @FunctionalInterface
    interface Check {
        /**
         * @param command the built-in, for example {@code cat}
         * @param location the absolute URI of the file, directory or URL
         * @throws SecurityException to refuse access
         */
        void check(CommandSession session, String command, String location);
    }

    // Posix built-ins that take no file argument. Every other built-in has all its arguments checked.
    private static final Set<String> NO_FILE_ARGS = set("echo", "sleep", "pwd", "clear", "date", "tmux", "ttop", "watch");
    // Posix built-ins that read standard input for a "-" argument
    private static final Set<String> STDIN_DASH = set("cat", "head", "tail", "wc", "less", "grep");
    // Posix built-ins that open their arguments as URLs resolved against the current directory, not as paths
    private static final Set<String> URL_ARGS = set("cat", "sort");

    private FileAccessGuard() {
    }

    static class GuardedPosix extends Posix {

        // Same as Posix.less() in Gogo, so that the arguments are parsed the same way
        private static final String[] LESS_USAGE = {
                "less -  file pager",
                "Usage: less [OPTIONS] [FILES]",
                "  -? --help                    Show help",
                "  -e --quit-at-eof             Exit on second EOF",
                "  -E --QUIT-AT-EOF             Exit on EOF",
                "  -F --quit-if-one-screen      Exit if entire file fits on first screen",
                "  -q --quiet --silent          Silent mode",
                "  -Q --QUIET --SILENT          Completely  silent",
                "  -S --chop-long-lines         Do not fold long lines",
                "  -i --ignore-case             Search ignores lowercase case",
                "  -I --IGNORE-CASE             Search ignores all case",
                "  -x --tabs                    Set tab stops",
                "  -N --LINE-NUMBERS            Display line number for each line",
                "     --no-init                 Disable terminal initialization",
                "     --no-keypad               Disable keypad handling"};

        private final Check check;

        GuardedPosix(CommandProcessor processor, Check check) {
            super(processor);
            this.check = check;
        }

        // Each built-in parses its arguments here, before it opens anything
        @Override
        protected Options parseOptions(CommandSession session, String[] usage, Object[] argv) throws Exception {
            Options opt = super.parseOptions(session, usage, argv);
            String command = String.valueOf(argv[0]);
            if (NO_FILE_ARGS.contains(command)) {
                return opt;
            }
            List<String> args = opt.args();
            if ("grep".equals(command) && !args.isEmpty()) {
                // grep PATTERN [FILES]
                args = args.subList(1, args.size());
            } else if ("ls".equals(command) && args.isEmpty()) {
                // ls lists the current directory
                args = Collections.singletonList(".");
            }
            for (String arg : args) {
                if (!("-".equals(arg) && STDIN_DASH.contains(command))) {
                    check.check(session, command, location(session, command, arg));
                }
            }
            return opt;
        }

        // Same as Posix.less() in Gogo, except for the pager: on a terminal, less starts a GuardedLess, which checks
        // the files opened from its prompt, and gives it the current directory. Without a terminal, there is no
        // prompt: Gogo copies the files to the output, and parseOptions() checks them.
        @Override
        protected void less(CommandSession session, Process process, String[] argv) throws Exception {
            if (!process.isTty(1)) {
                super.less(session, process, argv);
                return;
            }
            Options opt = parseOptions(session, LESS_USAGE, argv);
            List<Source> sources = new ArrayList<>();
            if (opt.args().isEmpty()) {
                opt.args().add("-");
            }
            for (String arg : opt.args()) {
                if ("-".equals(arg)) {
                    sources.add(new StdInSource(process));
                } else {
                    sources.add(new PathSource(session.currentDir().resolve(arg), arg));
                }
            }
            // parseOptions() has checked the arguments
            Less less = new GuardedLess(Shell.getTerminal(session), session.currentDir(),
                    location -> check.check(session, "less", location), sources);
            less.quitAtFirstEof = opt.isSet("QUIT-AT-EOF");
            less.quitAtSecondEof = opt.isSet("quit-at-eof");
            less.quiet = opt.isSet("quiet");
            less.veryQuiet = opt.isSet("QUIET");
            less.chopLongLines = opt.isSet("chop-long-lines");
            less.ignoreCaseAlways = opt.isSet("IGNORE-CASE");
            less.ignoreCaseCond = opt.isSet("ignore-case");
            if (opt.isSet("tabs")) {
                less.tabs(Collections.singletonList(opt.getNumber("tabs")));
            }
            less.printLineNumbers = opt.isSet("LINE-NUMBERS");
            less.quitIfOneScreen = opt.isSet("quit-if-one-screen");
            less.noInit = opt.isSet("no-init");
            less.noKeypad = opt.isSet("no-keypad");
            less.run(sources);
        }
    }

    /**
     * JLine's pager opens more files from its prompt: {@code :e} adds a file, or the files that a glob matches, and
     * {@code :n}, {@code :p} and {@code :x} go to them. It gives no hook before it opens a file, but it opens every
     * file with {@link #openSource()}, right after {@code :e} has added it. This pager removes there the files that
     * the check refuses, before any of them is opened. The user sees a refused file as a file that doesn't exist,
     * and a glob doesn't tell the names of the refused files that it matches.
     */
    static class GuardedLess extends Less {

        private final Consumer<String> check;
        // The files already allowed, so that each file is checked once, as the arguments of a built-in are
        private final Set<Source> allowed = Collections.newSetFromMap(new IdentityHashMap<>());

        /**
         * @param check gets the absolute URI of each file, and throws a {@link SecurityException} to refuse it
         * @param allowed the files already checked
         */
        GuardedLess(Terminal terminal, Path currentDir, Consumer<String> check, Collection<Source> allowed) {
            super(terminal, currentDir);
            this.check = check;
            this.allowed.addAll(allowed);
        }

        @Override
        protected void openSource() throws IOException {
            Source current = sources.get(sourceIdx);
            boolean currentRefused = false;
            for (Iterator<Source> it = sources.iterator(); it.hasNext();) {
                Source source = it.next();
                if (!isAllowed(source)) {
                    it.remove();
                    currentRefused |= source == current;
                }
            }
            if (currentRefused) {
                sourceIdx = Math.min(sourceIdx, sources.size() - 1);
                // As for a file that doesn't exist: :e goes back to the file it was showing and says it's not found
                throw new FileNotFoundException(current.getName());
            }
            for (int i = 0; i < sources.size(); i++) {
                if (sources.get(i) == current) {
                    sourceIdx = i;
                }
            }
            super.openSource();
        }

        private boolean isAllowed(Source source) {
            if (allowed.contains(source)) {
                return true;
            }
            Path path;
            if (source instanceof PathSource) {
                path = ((PathSource) source).getPath();
            } else if (source instanceof URLSource) {
                // JLine keeps the URL to itself. :e makes it from the name, resolved against the current directory,
                // and a file matched by a glob is named by its path.
                path = currentDir.resolve(source.getName());
            } else {
                // Standard input, or the help text
                return true;
            }
            try {
                check.accept(location(path));
            } catch (SecurityException e) {
                return false;
            }
            allowed.add(source);
            return true;
        }
    }

    // Same as the one of Posix in Gogo, which is private: the standard input of less
    private static class StdInSource implements Source {

        private final Process process;

        StdInSource(Process process) {
            this.process = process;
        }

        @Override
        public String getName() {
            return null;
        }

        @Override
        public InputStream read() {
            return process.in();
        }

        @Override
        public Long lines() {
            return null;
        }
    }

    static class GuardedBuiltin extends Builtin {

        // Same as Builtin.tac(), so that the arguments are parsed the same way
        private static final String[] TAC_USAGE = {
                "tac - capture stdin as String or List and optionally write to file.",
                "Usage: tac [-al] [FILE]",
                "  -a --append              append to FILE",
                "  -l --list                return List<String>",
                "  -? --help                show help"};

        // Same as Commands.history() in JLine, which Builtin.history() calls, so that the arguments are parsed the
        // same way
        private static final String[] HISTORY_USAGE = {
                "history -  list history of commands",
                "Usage: history [-dnrfEie] [-m match] [first] [last]",
                "       history -ARWI [filename]",
                "       history -s [old=new] [command]",
                "       history --clear",
                "       history --save",
                "  -? --help                       Displays command help",
                "     --clear                      Clear history",
                "     --save                       Save history",
                "  -m match                        If option -m is present the first argument is taken as a pattern",
                "                                  and only the history events matching the pattern will be shown",
                "  -d                              Print timestamps for each event",
                "  -f                              Print full time date stamps in the US format",
                "  -E                              Print full time date stamps in the European format",
                "  -i                              Print full time date stamps in ISO8601 format",
                "  -n                              Suppresses command numbers",
                "  -r                              Reverses the order of the commands",
                "  -A                              Appends the history out to the given file",
                "  -R                              Reads the history from the given file",
                "  -W                              Writes the history out to the given file",
                "  -I                              If added to -R, only the events that are not contained within the internal list are added",
                "                                  If added to -W or -A, only the events that are new since the last incremental operation",
                "                                  to the file are added",
                "  [first] [last]                  These optional arguments may be specified as a number or as a string. A negative number",
                "                                  is used as an offset to the current history event number. A string specifies the most",
                "                                  recent event beginning with the given string.",
                "  -e                              Uses the nano editor to edit the commands before executing",
                "  -s                              Re-executes the command without invoking an editor"};

        private final Check check;

        GuardedBuiltin(Check check) {
            this.check = check;
        }

        // tac FILE writes its standard input to FILE
        @Override
        public Object tac(CommandSession session, String[] argv) throws IOException {
            for (String arg : Options.compile(TAC_USAGE).parse(argv).args()) {
                check.check(session, "tac", location(session, "tac", arg));
            }
            return super.tac(session, argv);
        }

        // history -A, -R and -W append the history to FILE, read it from FILE and write it to FILE. Gogo's
        // Builtin.history() doesn't give JLine the current directory, so for now they fail on any FILE, but a later
        // Gogo that gives it would open FILE.
        @Override
        public void history(CommandSession session, String[] argv) throws Exception {
            Options opt = Options.compile(HISTORY_USAGE).parse(argv);
            if (opt.isSet("A") || opt.isSet("R") || opt.isSet("W")) {
                for (String arg : opt.args()) {
                    check.check(session, "history", location(session, "history", arg));
                }
            }
            super.history(session, argv);
        }
    }

    // The location the built-in opens, made absolute and normalized so that ACL rules can match it.
    // A local file gets the same location whichever built-in opens it.
    static String location(CommandSession session, String command, String arg) {
        try {
            Path cwd = session.currentDir();
            Path path;
            if (URL_ARGS.contains(command)) {
                URI uri = cwd.toUri().resolve(arg).normalize();
                if (!"file".equalsIgnoreCase(uri.getScheme())) {
                    return uri.toString();
                }
                path = Paths.get(uri);
            } else {
                path = cwd.resolve(arg);
            }
            return location(path);
        } catch (RuntimeException e) {
            // The built-in fails on it too, but check what was asked for anyway
            return arg;
        }
    }

    static String location(Path path) {
        return path.toAbsolutePath().normalize().toUri().toString();
    }

    private static Set<String> set(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }
}
