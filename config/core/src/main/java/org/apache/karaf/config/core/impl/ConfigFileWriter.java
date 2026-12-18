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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.util.Dictionary;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import org.apache.felix.cm.json.io.Configurations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes configuration files so that they are never read empty or incomplete.
 *
 * <p>FileInstall polls the configuration files, and loads a file again when its last modification time or size
 * changed, which is the case after each write. A file written in place is truncated first: read at that moment, it
 * holds no property, or only some of them, and FileInstall then pushes that content to the configuration, before
 * writing the configuration back to the file. Every property not read is then lost, from the configuration and from
 * the file.</p>
 *
 * <p>So the content is written to a temporary file in the same directory, which then replaces the configuration
 * file in a single atomic move: a reader gets either the previous content or the new one. When the file can't be
 * replaced without changing it otherwise, it is written in place, as before:</p>
 * <ul>
 *     <li>the file is owned by another user, has another group or another ACL than a new file of the directory, or
 *     has several hard links (except on Windows, where Java doesn't give the number of links: such a file is
 *     replaced there, and its other links keep the previous content);</li>
 *     <li>no file can be created in the directory, or the file system can't move a file atomically;</li>
 *     <li>the file is still open by a reader after a few attempts (on Windows, a file open without sharing delete
 *     access can't be replaced).</li>
 * </ul>
 * <p>A symbolic link is followed: the file it points to is replaced, not the link.</p>
 */
final class ConfigFileWriter {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigFileWriter.class);

    /**
     * How many times to try to replace a file that is open by a reader, and how long to wait between two attempts.
     */
    static final int MOVE_ATTEMPTS = 10;
    static final long MOVE_RETRY_DELAY = 10;

    private ConfigFileWriter() {
    }

    /**
     * Write a configuration file.
     *
     * @param file the configuration file, created if it does not exist.
     * @param content the complete content of the file.
     * @return {@code true} if the file was replaced at once, {@code false} if it was written in place.
     */
    static boolean write(File file, byte[] content) throws IOException {
        Path target = file.toPath().toAbsolutePath();
        if (Files.exists(target)) {
            target = target.toRealPath();
        }
        if (replace(target, content)) {
            return true;
        }
        writeContent(target, content);
        return false;
    }

    /**
     * Write a JSON configuration file, in the default charset, as a {@link java.io.FileWriter}.
     *
     * @param file the configuration file, created if it does not exist.
     * @param configuration the configuration properties to write.
     */
    static void writeJson(File file, Dictionary<String, Object> configuration) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(content, Charset.defaultCharset())) {
            Configurations.buildWriter().build(writer).writeConfiguration(configuration);
        }
        write(file, content.toByteArray());
    }

    /**
     * Write the content of a file in place. Not with an NIO channel, which can't be written by an interrupted thread,
     * as a shell command stopped with Ctrl-C.
     */
    private static void writeContent(Path file, byte[] content) throws IOException {
        try (OutputStream out = new FileOutputStream(file.toFile())) {
            out.write(content);
        }
    }

    /**
     * Replace a file by a temporary file holding the content.
     *
     * @return {@code true} if the file was replaced, {@code false} if it has to be written in place.
     */
    private static boolean replace(Path target, byte[] content) {
        Path temp;
        try {
            temp = createTemp(target);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Can't create a temporary file next to {}, writing it in place", target, e);
            return false;
        }
        boolean moved = false;
        try {
            if (Files.exists(target) && !sameAccess(target, temp)) {
                LOGGER.debug("{} can't be replaced without changing its owner, group, ACL or links, writing it in place", target);
                return false;
            }
            // only now that the temporary file has the permissions of the file
            writeContent(temp, content);
            for (int attempt = 1; ; attempt++) {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    moved = true;
                    return true;
                } catch (AtomicMoveNotSupportedException e) {
                    LOGGER.debug("{} can't be replaced atomically, writing it in place", target, e);
                    return false;
                } catch (FileSystemException e) {
                    // on Windows, the file is open by a reader
                    if (attempt >= MOVE_ATTEMPTS) {
                        LOGGER.debug("Can't replace {}, writing it in place", target, e);
                        return false;
                    }
                    Thread.sleep(MOVE_RETRY_DELAY);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Can't replace {}, writing it in place", target, e);
            return false;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    LOGGER.debug("Can't delete the temporary file {}", temp, e);
                }
            }
        }
    }

    /**
     * Create an empty temporary file next to a file. It is hidden, and has no configuration extension, so that
     * FileInstall never loads it. It gets the default permissions of a new file, as a file written in place.
     */
    private static Path createTemp(Path target) throws IOException {
        for (int attempt = 1; ; attempt++) {
            Path temp = target.resolveSibling("." + target.getFileName() + "."
                    + Long.toUnsignedString(ThreadLocalRandom.current().nextLong(), 36) + ".tmp");
            try {
                return Files.createFile(temp);
            } catch (FileAlreadyExistsException e) {
                if (attempt >= 10) {
                    throw e;
                }
            }
        }
    }

    /**
     * Give the temporary file the permissions of the file, and check that it has the same owner, group and ACL, and
     * that the file has no other hard link: replacing the file must not change who can read and write it.
     */
    private static boolean sameAccess(Path file, Path temp) throws IOException {
        if (!Objects.equals(Files.getOwner(file), Files.getOwner(temp))) {
            return false;
        }
        PosixFileAttributeView posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            PosixFileAttributes attributes = posix.readAttributes();
            if (!Objects.equals(attributes.group(), Files.readAttributes(temp, PosixFileAttributes.class).group())) {
                return false;
            }
            Files.setPosixFilePermissions(temp, attributes.permissions());
        }
        AclFileAttributeView acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl != null && !Objects.equals(acl.getAcl(), Files.getFileAttributeView(temp, AclFileAttributeView.class).getAcl())) {
            return false;
        }
        return links(file) <= 1;
    }

    /**
     * The number of hard links of a file, or 1 if the file system does not tell (Windows).
     */
    private static int links(Path file) {
        try {
            Object links = Files.getAttribute(file, "unix:nlink");
            return links instanceof Number ? ((Number) links).intValue() : 1;
        } catch (IOException | RuntimeException e) {
            return 1;
        }
    }

}
