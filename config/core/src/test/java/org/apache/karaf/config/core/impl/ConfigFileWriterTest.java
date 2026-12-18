/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.karaf.config.core.impl;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeNoException;
import static org.junit.Assume.assumeTrue;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ConfigFileWriterTest {

    private static final byte[] LONG = ("# a configuration\n" + String.join("", Collections.nCopies(50, "key=a value long enough to be written in several steps\n")))
            .getBytes(ISO_8859_1);
    private static final byte[] SHORT = "key=value\nother=value\n".getBytes(ISO_8859_1);

    private Path directory;
    private Path file;

    @Before
    public void setUp() throws Exception {
        directory = Files.createTempDirectory("karaf-config-file-writer").toRealPath();
        file = directory.resolve("my.pid.cfg");
    }

    @After
    public void tearDown() throws Exception {
        if (isPosix()) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path path : files.sorted((a, b) -> b.compareTo(a)).collect(Collectors.toList())) {
                Files.deleteIfExists(path);
            }
        }
    }

    /**
     * FileInstall polls the configuration files, and loads a file written by Karaf: it must never read it empty or
     * incomplete.
     */
    @Test
    public void aConcurrentReaderNeverSeesAnIncompleteFile() throws Exception {
        ConfigFileWriter.write(file.toFile(), LONG);
        // On Windows, a file can't be replaced while it is open: the writer tries again, then writes it in place. A
        // reader that always has it open would make that happen, so there it pauses between two reads, as FileInstall
        // does between two polls.
        boolean pause = System.getProperty("os.name").startsWith("Windows");
        AtomicBoolean writing = new AtomicBoolean(true);
        List<String> incomplete = Collections.synchronizedList(new ArrayList<>());
        Thread reader = new Thread(() -> {
            while (writing.get()) {
                try {
                    byte[] content = Files.readAllBytes(file);
                    if (!java.util.Arrays.equals(content, LONG) && !java.util.Arrays.equals(content, SHORT)) {
                        incomplete.add(new String(content, ISO_8859_1));
                    }
                } catch (IOException e) {
                    // on Windows, the file can't be opened while it is replaced
                }
                if (pause) {
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        });
        int inPlace = 0;
        reader.start();
        try {
            for (int i = 0; i < 300; i++) {
                if (!ConfigFileWriter.write(file.toFile(), i % 2 == 0 ? SHORT : LONG)) {
                    inPlace++;
                }
            }
        } finally {
            writing.set(false);
            reader.join();
        }
        assertEquals("Incomplete contents read: " + incomplete.size() + ", writes in place: " + inPlace,
                Collections.emptyList(), incomplete);
        assertEquals("Writes in place", 0, inPlace);
        assertArrayEquals(LONG, Files.readAllBytes(file));
        assertEquals("No temporary file left", Collections.singletonList(file), list());
    }

    @Test
    public void createsTheFileWithTheDefaultPermissions() throws Exception {
        assumeTrue(isPosix());
        Path reference = directory.resolve("reference.cfg");
        try (FileOutputStream out = new FileOutputStream(reference.toFile())) {
            out.write(SHORT);
        }

        ConfigFileWriter.write(file.toFile(), SHORT);

        assertArrayEquals(SHORT, Files.readAllBytes(file));
        assertEquals(Files.getPosixFilePermissions(reference), Files.getPosixFilePermissions(file));
    }

    @Test
    public void keepsThePermissionsOfTheFile() throws Exception {
        assumeTrue(isPosix());
        Files.write(file, LONG);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
        Object fileKey = Files.readAttributes(file, "basic:fileKey").get("fileKey");

        ConfigFileWriter.write(file.toFile(), SHORT);

        assertArrayEquals(SHORT, Files.readAllBytes(file));
        assertEquals(PosixFilePermissions.fromString("rw-r-----"), Files.getPosixFilePermissions(file));
        assertNotEquals("Replaced, not written in place", fileKey, Files.readAttributes(file, "basic:fileKey").get("fileKey"));
        assertEquals(Collections.singletonList(file), list());
    }

    @Test
    public void replacesTheFileASymbolicLinkPointsTo() throws Exception {
        Path target = Files.createDirectory(directory.resolve("shared")).resolve("my.pid.cfg");
        Files.write(target, LONG);
        try {
            Files.createSymbolicLink(file, target);
        } catch (IOException | UnsupportedOperationException e) {
            assumeNoException(e);
        }

        ConfigFileWriter.write(file.toFile(), SHORT);

        assertTrue("Still a symbolic link", Files.isSymbolicLink(file));
        assertEquals(target, Files.readSymbolicLink(file));
        assertArrayEquals(SHORT, Files.readAllBytes(target));
    }

    @Test
    public void writesAFileWithSeveralHardLinksInPlace() throws Exception {
        Path other = directory.resolve("other.cfg");
        Files.write(other, LONG);
        try {
            Files.createLink(file, other);
            // Java gives the number of links of a file on Unix only: on Windows, the file is replaced
            Files.getAttribute(file, "unix:nlink");
        } catch (IOException | UnsupportedOperationException e) {
            assumeNoException(e);
        }

        assertFalse("Written in place", ConfigFileWriter.write(file.toFile(), SHORT));

        assertArrayEquals(SHORT, Files.readAllBytes(file));
        assertArrayEquals("Both links still name the same file", SHORT, Files.readAllBytes(other));
    }

    @Test
    public void writesTheFileInPlaceWhenTheDirectoryIsReadOnly() throws Exception {
        assumeTrue(isPosix());
        Files.write(file, LONG);
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        assumeFalse("Not as a user who can write anyway", Files.isWritable(directory));

        ConfigFileWriter.write(file.toFile(), SHORT);

        assertArrayEquals(SHORT, Files.readAllBytes(file));
        assertEquals(Collections.singletonList(file), list());
    }

    private boolean isPosix() {
        return Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null;
    }

    private List<Path> list() throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.sorted().collect(Collectors.toList());
        }
    }

}
