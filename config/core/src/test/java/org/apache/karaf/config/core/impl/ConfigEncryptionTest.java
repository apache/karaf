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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Hashtable;
import java.util.List;

import org.apache.felix.utils.properties.TypedProperties;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.easymock.EasyMock.createMock;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNoException;
import static org.junit.Assume.assumeNotNull;

public class ConfigEncryptionTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final ConfigEncryptionImpl encryption = new ConfigEncryptionImpl();
    private Path keyFile;

    @Before
    public void setUp() {
        keyFile = folder.getRoot().toPath().resolve("my.key");
        System.setProperty(ConfigEncryptionImpl.KEY_FILE_SYS_PROP, keyFile.toString());
    }

    @After
    public void tearDown() {
        System.clearProperty(ConfigEncryptionImpl.KEY_FILE_SYS_PROP);
    }

    private Hashtable<String, Object> process(String key, Object value) {
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put("service.pid", "my.pid");
        properties.put(key, value);
        new EncryptionConfigurationPlugin(encryption).modifyConfiguration(null, properties);
        return properties;
    }

    @Test
    public void encryptAndDecrypt() throws Exception {
        assertEquals(keyFile.toFile(), encryption.createKey());
        for (String value : Arrays.asList("secret", "", "p$\\]${x}$[env:PATH] \u00e9\u20ac")) {
            String encrypted = encryption.encrypt(value);
            assertTrue(encrypted, encrypted.matches("\\$\\[enc:[0-9a-f]{8}:[A-Za-z0-9_-]+]"));
            assertNotEquals("a new IV each time", encrypted, encryption.encrypt(value));
            assertEquals(value, process("password", encrypted).get("password"));
        }
    }

    @Test
    public void decryptInsideOtherValues() throws Exception {
        encryption.createKey();
        String a = encryption.encrypt("one");
        String b = encryption.encrypt("two");
        assertEquals("x=one;y=two;", process("url", "x=" + a + ";y=" + b + ";").get("url"));
        assertArrayEquals(new String[] { "one", "plain" }, (String[]) process("array", new String[] { a, "plain" }).get("array"));
        assertEquals(Arrays.asList("plain", "two", 3), process("list", Arrays.asList("plain", b, 3)).get("list"));
    }

    @Test
    public void otherValuesAreNotChanged() {
        // no key file: it is only needed for encrypted values
        for (Object value : Arrays.asList("plain", "$[secret:x]", "ENC(abc)", 12, new String[] { "a" }, Arrays.asList("a"))) {
            assertSame(value, process("key", value).get("key"));
        }
    }

    @Test
    public void valuesThatCantBeDecryptedAreNotChanged() throws Exception {
        encryption.createKey();
        String encrypted = encryption.encrypt("secret");
        int middle = encrypted.length() - 10;
        String modified = encrypted.substring(0, middle) + (encrypted.charAt(middle) == 'A' ? 'B' : 'A') + encrypted.substring(middle + 1);
        for (String value : Arrays.asList(modified, "$[enc:]", "$[enc:abc]", "$[enc:abc:def]",
                encrypted.substring(0, 14) + ":]", encrypted.substring(0, 14) + ":AAAA]", encrypted.substring(0, 14) + ":***]")) {
            assertEquals(value, process("password", value).get("password"));
        }
        Files.delete(keyFile);
        assertEquals(encrypted, process("password", encrypted).get("password"));
        encryption.createKey();
        assertEquals(encrypted, process("password", encrypted).get("password"));
    }

    @Test
    public void rotatedKeysStillDecrypt() throws Exception {
        assertThrows(IOException.class, encryption::rotateKey);
        encryption.createKey();
        String before = encryption.encrypt("secret");
        encryption.rotateKey();
        String after = encryption.encrypt("secret");
        assertNotEquals(before.substring(0, 14), after.substring(0, 14));
        assertEquals("secret", process("password", before).get("password"));
        assertEquals("secret", process("password", after).get("password"));
        assertEquals(2, Files.readAllLines(keyFile).size());
        try (var files = Files.list(folder.getRoot().toPath())) {
            assertEquals("no temporary file left", 1, files.count());
        }
    }

    @Test
    public void failedRotationKeepsTheKeyFile() throws Exception {
        encryption.createKey();
        String content = Files.readString(keyFile);
        // a file with several links can't be replaced
        try {
            Files.createLink(folder.getRoot().toPath().resolve("link"), keyFile);
            // Java gives the number of links of a file on Unix only: on Windows, the file is replaced
            Files.getAttribute(keyFile, "unix:nlink");
        } catch (IOException | UnsupportedOperationException e) {
            assumeNoException(e);
        }
        assertThrows(IOException.class, encryption::rotateKey);
        assertEquals(content, Files.readString(keyFile));
    }

    @Test
    public void invalidKeyPathDoesNotStopTheOtherProperties() throws Exception {
        encryption.createKey();
        String encrypted = encryption.encrypt("secret");
        System.setProperty(ConfigEncryptionImpl.KEY_FILE_SYS_PROP, keyFile + "\0x");
        assertEquals(encrypted, process("password", encrypted).get("password"));
    }

    @Test
    public void existingKeyFileIsNotReplaced() throws Exception {
        encryption.createKey();
        String content = Files.readString(keyFile);
        assertThrows(IOException.class, encryption::createKey);
        assertEquals(content, Files.readString(keyFile));
    }

    @Test
    public void keyFileIsOnlyReadableByItsOwner() throws Exception {
        assumeNotNull(Files.getFileAttributeView(folder.getRoot().toPath(), PosixFileAttributeView.class));
        encryption.createKey();
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)));
        encryption.rotateKey();
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)));
    }

    @Test
    public void invalidKeyFilesAreReportedWithoutTheirContent() throws Exception {
        for (String content : List.of("", "# nothing", "justonefield", "id c2hvcnQ=", "id not-base64!", "a:b c2hvcnQ=")) {
            Files.writeString(keyFile, content);
            String message = assertThrows(IOException.class, () -> encryption.encrypt("secret")).getMessage();
            assertFalse(message, message.contains("c2hvcnQ") || message.contains("not-base64") || message.contains("secret"));
        }
    }

    @Test
    public void encryptedValuesAreStoredUnchanged() throws Exception {
        encryption.createKey();
        String encrypted = encryption.encrypt("secret");
        ConfigRepositoryImpl repository = new ConfigRepositoryImpl(createMock(org.osgi.service.cm.ConfigurationAdmin.class));
        for (String name : List.of("my.pid.cfg", "my.pid.config", "my.pid.cfg.json")) {
            File file = folder.newFile(name);
            TypedProperties properties = new TypedProperties();
            properties.put("password", encrypted);
            repository.store(properties, file);
            assertTrue(name, Files.readString(file.toPath()).contains(encrypted));
            assertEquals(name, encrypted, ConfigRepositoryImpl.load(file).get("password"));
        }
    }

}
