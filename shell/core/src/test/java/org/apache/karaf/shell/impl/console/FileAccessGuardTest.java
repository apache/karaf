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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

import org.apache.felix.gogo.jline.Shell;
import org.apache.felix.gogo.runtime.threadio.ThreadIOImpl;
import org.apache.felix.service.command.CommandSession;
import org.apache.karaf.shell.api.console.Session;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.terminal.Terminal;
import org.jline.terminal.impl.DumbTerminal;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FileAccessGuardTest {

    private static final String SECRET = "s3cr3t-content";
    private static final String HISTORY_ENTRY = "echo history-entry";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final List<String> checked = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean deny;
    private ThreadIOImpl threadIO;
    private SessionFactoryImpl factory;
    private Path dir;
    private Path secret;

    @Before
    public void setUp() throws Exception {
        threadIO = new ThreadIOImpl();
        threadIO.start();
        factory = new SessionFactoryImpl(threadIO) {
            @Override
            protected void checkFileAccess(CommandSession session, String command, String location) {
                checked.add(command + " " + location);
                if (deny) {
                    throw new SecurityException("Insufficient credentials to access " + location);
                }
            }
        };
        dir = tmp.getRoot().toPath().toRealPath();
        secret = dir.resolve("secret.txt");
        Files.write(secret, (SECRET + "\n").getBytes(StandardCharsets.UTF_8));
    }

    @After
    public void tearDown() {
        if (factory != null) {
            factory.stop();
        }
        if (threadIO != null) {
            threadIO.stop();
        }
    }

    private String execute(String command) {
        return execute(command, false);
    }

    // With history, the session gets a line reader whose history holds HISTORY_ENTRY, as a console session does
    private String execute(String command, boolean history) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(out, true);
        Session session = factory.create(new ByteArrayInputStream(new byte[0]), ps, ps);
        session.currentDir(dir);
        Terminal terminal = null;
        try {
            if (history) {
                terminal = new DumbTerminal(new ByteArrayInputStream(new byte[0]), ps);
                LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
                reader.getHistory().attach(reader);
                reader.getHistory().add(HISTORY_ENTRY);
                session.put(Shell.VAR_READER, reader);
            }
            Object result = session.execute(command);
            if (result != null) {
                ps.println(result);
            }
        } catch (Exception e) {
            ps.println(e);
        } finally {
            session.close();
            if (terminal != null) {
                try {
                    terminal.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
        return out.toString();
    }

    private String uri(Path path) {
        return path.toUri().toString();
    }

    // An absolute path as a shell argument, for the built-ins that open their arguments as paths (not cat and sort,
    // which open them as URLs). Gogo treats '\' as an escape character, so Windows separators are replaced by '/'.
    private static String arg(Path path) {
        return "'" + path.toString().replace(File.separatorChar, '/') + "'";
    }

    @Test
    public void allowedFileIsCheckedThenRead() {
        assertTrue(execute("cat secret.txt").contains(SECRET));
        assertEquals(Collections.singletonList("cat " + uri(secret)), checked);
    }

    @Test
    public void deniedFilesAreNotRead() {
        deny = true;
        for (String command : new String[] {"cat", "head", "tail", "wc -c", "sort", "less", "grep -i S3CR3T"}) {
            checked.clear();
            String output = execute(command + " secret.txt");
            assertFalse(command + " read the file: " + output, output.contains(SECRET) || output.contains(" 15 "));
            assertTrue(command + ": " + output, output.contains("Insufficient credentials"));
            String name = command.split(" ")[0];
            // grep's pattern isn't a file
            assertEquals(Collections.singletonList(name + " " + uri(secret)), checked);
        }
    }

    @Test
    public void standardInputIsNotChecked() {
        deny = true;
        assertOutput("echo hello | grep --color=never hell", "hello");
        assertOutput("echo hello | grep --color=never hell -", "hello");
        assertOutput("echo hello | cat", "hello");
        assertOutput("echo hello | cat -", "hello");
        assertOutput("echo hello | head -n 1 -", "hello");
        assertOutput("echo hello | tail -n 1", "hello");
        assertOutput("echo hello | sort", "hello");
        assertOutput("echo hello | wc -l", "1");
        // less needs a terminal, which a headless session doesn't have: only check that it isn't refused
        String less = execute("echo hello | less");
        assertFalse(less, less.contains("Insufficient credentials"));
        assertOutput("echo hello | tac", "hello");
        assertEquals(Collections.emptyList(), checked);
    }

    private void assertOutput(String command, String expected) {
        String output = execute(command);
        assertTrue(command + ": " + output, output.contains(expected) && !output.contains("Insufficient credentials"));
    }

    @Test
    public void tacDoesNotWriteADeniedFile() {
        deny = true;
        Path target = dir.resolve("written.txt");
        String output = execute("echo hello | tac " + arg(target));
        assertTrue(output, output.contains("Insufficient credentials"));
        assertFalse(Files.exists(target));
        assertEquals(Collections.singletonList("tac " + uri(target)), checked);

        checked.clear();
        execute("echo hello | tac -a " + arg(target));
        assertFalse(Files.exists(target));
        assertEquals(Collections.singletonList("tac " + uri(target)), checked);
    }

    @Test
    public void historyFilesAreChecked() {
        deny = true;
        Path target = dir.resolve("history.txt");
        for (String option : new String[] {"-W", "-A", "-WI", "-I -A"}) {
            checked.clear();
            String output = execute("history " + option + " " + arg(target), true);
            assertTrue(option + ": " + output, output.contains("Insufficient credentials"));
            assertFalse(option, Files.exists(target));
            assertEquals(Collections.singletonList("history " + uri(target)), checked);
        }

        checked.clear();
        String output = execute("history -R " + arg(secret), true);
        assertTrue(output, output.contains("Insufficient credentials"));
        assertEquals(Collections.singletonList("history " + uri(secret)), checked);

        // FILE is resolved against the current directory
        checked.clear();
        execute("history -W history.txt", true);
        assertEquals(Collections.singletonList("history " + uri(target)), checked);
    }

    @Test
    public void historyWithoutFileIsNotChecked() {
        deny = true;
        String output = execute("history", true);
        assertTrue(output, output.contains(HISTORY_ENTRY));
        // -m takes its pattern from the arguments, which isn't a file
        output = execute("history -m 'echo*'", true);
        assertTrue(output, output.contains(HISTORY_ENTRY));
        assertEquals(Collections.emptyList(), checked);
    }

    @Test
    public void lsAndCdAreChecked() {
        deny = true;
        String output = execute("shell:ls " + arg(dir));
        assertFalse(output, output.contains("secret.txt"));
        assertEquals(Collections.singletonList("ls " + uri(dir)), checked);

        checked.clear();
        // ls lists the current directory
        execute("shell:ls");
        assertEquals(Collections.singletonList("ls " + uri(dir)), checked);

        checked.clear();
        execute("cd " + arg(dir));
        assertEquals(Collections.singletonList("cd " + uri(dir)), checked);
    }

    @Test
    public void urlsAreCheckedBeforeTheyAreOpened() {
        deny = true;
        String output = execute("cat http://127.0.0.1:1/internal");
        assertTrue(output, output.contains("Insufficient credentials"));
        assertFalse(output, output.contains("ConnectException"));
        assertEquals(Collections.singletonList("cat http://127.0.0.1:1/internal"), checked);

        checked.clear();
        execute("sort " + uri(secret));
        assertEquals(Collections.singletonList("sort " + uri(secret)), checked);
    }

    @Test
    public void relativeLocationsAreResolvedAndNormalized() throws Exception {
        Path sub = Files.createDirectory(dir.resolve("sub"));
        String output = execute("cd " + arg(sub) + " ; cat ../secret.txt ; head ../sub/../secret.txt");
        assertTrue(output, output.contains(SECRET));
        assertEquals(List.of("cd " + uri(sub), "cat " + uri(secret), "head " + uri(secret)), checked);
    }

    // Runs command in a console session, whose terminal reads keys as the console reads the keys the user types.
    // Gogo starts the pager of less, because its output isn't redirected. keys must end with q, which quits it.
    private String less(String command, String keys) throws IOException {
        // A console session reads etc/org.apache.karaf.shell.cfg and the history file
        Properties previousProperties = (Properties) System.getProperties().clone();
        System.setProperty("karaf.etc", tmp.newFolder().getPath());
        System.setProperty("karaf.history", tmp.newFile().getPath());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(out, true);
        Session session = factory.create(new ByteArrayInputStream(keys.getBytes(StandardCharsets.UTF_8)), ps, ps,
                null, "UTF-8", null);
        try {
            session.currentDir(dir);
            session.execute(command);
        } catch (Exception e) {
            ps.println(e);
        } finally {
            session.close();
            System.setProperties(previousProperties);
        }
        return out.toString();
    }

    // An absolute glob that matches only path, with '/' as separator as a user types it
    private static String glob(Path path) {
        String name = path.toString().replace(File.separatorChar, '/');
        return name.substring(0, name.length() - 1) + "?";
    }

    @Test(timeout = 60000)
    public void lessOnATerminalChecksItsArgumentsOnce() throws Exception {
        String output = less("less secret.txt", "q");
        assertTrue(output, output.contains(SECRET));
        assertEquals(Collections.singletonList("less " + uri(secret)), checked);

        checked.clear();
        deny = true;
        output = less("less secret.txt", "q");
        assertFalse(output, output.contains(SECRET));
        assertTrue(output, output.contains("Insufficient credentials"));
        assertEquals(Collections.singletonList("less " + uri(secret)), checked);
    }

    // :e opens a prompt, where the user types a file, resolved against the current directory, or a glob
    @Test(timeout = 60000)
    public void lessOpensAllowedFilesFromItsPrompt() throws Exception {
        Path nested = Files.createDirectory(dir.resolve("sub")).resolve("nested.txt");
        Files.write(nested, (SECRET + "-nested\n").getBytes(StandardCharsets.UTF_8));
        String[][] cases = {
                {"secret.txt", uri(secret)},
                {"sub/nested.txt", uri(nested)},
                {glob(secret), uri(secret)},
                {glob(nested), uri(nested)},
                {"secret.tx?", uri(secret)}};
        for (String[] c : cases) {
            checked.clear();
            String output = less("echo hello | less", ":e" + c[0] + "\rq");
            assertTrue(c[0] + ": " + output, output.contains(SECRET));
            assertEquals(c[0], Collections.singletonList("less " + c[1]), checked);
        }
    }

    @Test(timeout = 60000)
    public void lessDoesNotOpenDeniedFilesFromItsPrompt() throws Exception {
        deny = true;
        Path other = dir.resolve("other.txt");
        Files.write(other, (SECRET + "-other\n").getBytes(StandardCharsets.UTF_8));
        String[][] cases = {
                {"secret.txt", uri(secret)},
                {glob(secret), uri(secret)},
                {"secret.tx?", uri(secret)},
                {"*.txt", uri(other), uri(secret)}};
        for (String[] c : cases) {
            checked.clear();
            // Then :n, :p and :x go to the next, previous and first file, and = shows the current one
            String output = less("echo hello | less", ":e" + c[0] + "\r:n:p:x=q");
            assertFalse(c[0] + ": " + output, output.contains(SECRET));
            // The pager is still there, and hasn't failed
            assertTrue(c[0] + ": " + output, output.contains("hello") && !output.contains("Exception"));
            // It says so as for a file that doesn't exist, in a message cut at the width of the terminal
            if (!glob(secret).equals(c[0])) {
                assertTrue(c[0] + ": " + output, output.contains(c[0] + " not found"));
            }
            if (!"secret.txt".equals(c[0])) {
                // A glob doesn't tell the names of the denied files it matches
                assertFalse(c[0] + ": " + output, output.contains("secret.txt") || output.contains("other.txt"));
            }
            List<String> expected = new ArrayList<>(Arrays.asList(c).subList(1, c.length));
            expected.replaceAll(location -> "less " + location);
            List<String> actual = new ArrayList<>(checked);
            Collections.sort(actual);
            assertEquals(c[0], expected, actual);
        }
    }

    @Test
    public void commandsWithoutFilesAreNotChecked() {
        deny = true;
        assertTrue(execute("echo " + arg(secret)).contains(secret.toString().replace(File.separatorChar, '/')));
        execute("pwd");
        execute("date");
        assertEquals(Collections.emptyList(), checked);
        assertTrue(new File(secret.toString()).exists());
    }
}
