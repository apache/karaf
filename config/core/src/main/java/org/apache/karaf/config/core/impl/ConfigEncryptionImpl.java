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
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.apache.karaf.config.core.ConfigEncryption;

/**
 * Encrypts values with AES-256-GCM. An encrypted value is <code>$[enc:keyId:data]</code>, where the data is the IV
 * followed by the encrypted text, in URL safe Base64.
 *
 * <p>The key file holds one key per line, as an id and the Base64 key. The first one is the current key. The file is
 * read each time it is needed, so a change does not require a restart.</p>
 */
public class ConfigEncryptionImpl implements ConfigEncryption {

    public static final String KEY_FILE_SYS_PROP = "karaf.config.encryption.key.file";
    public static final String KEY_FILE_ENV_VAR = "KARAF_CONFIG_ENCRYPTION_KEY_FILE";
    public static final String DEFAULT_KEY_FILE = "encryption.key";

    private static final Pattern ENCRYPTED = Pattern.compile("\\$\\[enc:([^\\]]*)\\]");

    private static final int KEY_LENGTH = 32;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();

    static File getKeyFile() {
        String file = System.getProperty(KEY_FILE_SYS_PROP);
        if (file == null || file.isBlank()) {
            file = System.getenv(KEY_FILE_ENV_VAR);
        }
        if (file == null || file.isBlank()) {
            return new File(System.getProperty("karaf.etc"), DEFAULT_KEY_FILE);
        }
        return new File(file.trim());
    }

    @Override
    public synchronized File createKey() throws IOException {
        File file = getKeyFile();
        Path path = file.toPath().toAbsolutePath();
        try {
            // only the owner can read the file, from the start
            if (Files.getFileAttributeView(path.getParent(), PosixFileAttributeView.class) != null) {
                Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(path);
            }
        } catch (FileAlreadyExistsException e) {
            throw new IOException("The key file " + file + " already exists", e);
        }
        try {
            Files.writeString(path, newKey(Map.of()));
        } catch (IOException e) {
            // an empty file would prevent another attempt
            Files.deleteIfExists(path);
            throw e;
        }
        return file;
    }

    @Override
    public synchronized File rotateKey() throws IOException {
        File file = getKeyFile();
        // check the existing keys first
        Map<String, SecretKey> keys = readKeys(file);
        Path path = file.toPath().toRealPath();
        String content = newKey(keys) + Files.readString(path);
        // never written in place: a failure would lose the existing keys
        if (!ConfigFileWriter.replace(path, content.getBytes(StandardCharsets.UTF_8))) {
            throw new IOException("Can't replace the key file " + file + ", it was not changed");
        }
        return file;
    }

    private String newKey(Map<String, SecretKey> existing) {
        byte[] idBytes = new byte[4];
        String id;
        do {
            random.nextBytes(idBytes);
            id = HexFormat.of().formatHex(idBytes);
        } while (existing.containsKey(id));
        byte[] key = new byte[KEY_LENGTH];
        random.nextBytes(key);
        return id + " " + Base64.getEncoder().encodeToString(key) + "\n";
    }

    private static Map<String, SecretKey> readKeys(File file) throws IOException {
        if (!file.exists()) {
            throw new FileNotFoundException("There is no key file " + file + ", use config:key-create to create it");
        }
        Map<String, SecretKey> keys = new LinkedHashMap<>();
        int number = 0;
        for (String line : Files.readAllLines(file.toPath())) {
            number++;
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            byte[] key = null;
            if (parts.length == 2 && parts[0].matches("[A-Za-z0-9_-]+")) {
                try {
                    key = Base64.getDecoder().decode(parts[1]);
                } catch (IllegalArgumentException e) {
                    // reported below, without the content of the line
                }
            }
            if (key == null || key.length != KEY_LENGTH) {
                throw new IOException("Line " + number + " of the key file " + file + " is not a valid key");
            }
            keys.putIfAbsent(parts[0], new SecretKeySpec(key, "AES"));
        }
        if (keys.isEmpty()) {
            throw new IOException("The key file " + file + " has no key");
        }
        return keys;
    }

    @Override
    public String encrypt(String value) throws IOException {
        Map.Entry<String, SecretKey> current = readKeys(getKeyFile()).entrySet().iterator().next();
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(iv);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(iv);
        try {
            data.write(cipher(Cipher.ENCRYPT_MODE, current.getValue(), iv).doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IOException("Can't encrypt the value", e);
        }
        return "$[enc:" + current.getKey() + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(data.toByteArray()) + "]";
    }

    static boolean isEncrypted(String value) {
        return ENCRYPTED.matcher(value).find();
    }

    /**
     * Replace the encrypted parts of a value.
     *
     * @throws IOException if one of them can't be decrypted. The message does not hold any part of the value.
     */
    String decrypt(String value) throws IOException {
        Map<String, SecretKey> keys = readKeys(getKeyFile());
        Matcher matcher = ENCRYPTED.matcher(value);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(decryptData(matcher.group(1), keys)));
        }
        return matcher.appendTail(result).toString();
    }

    private static String decryptData(String text, Map<String, SecretKey> keys) throws IOException {
        int separator = text.indexOf(':');
        if (separator < 0) {
            throw new IOException("the encrypted value is not valid");
        }
        SecretKey key = keys.get(text.substring(0, separator));
        if (key == null) {
            throw new IOException("the key used to encrypt the value is not in the key file " + getKeyFile());
        }
        try {
            byte[] data = Base64.getUrlDecoder().decode(text.substring(separator + 1));
            if (data.length < IV_LENGTH) {
                throw new IOException("the encrypted value is not valid");
            }
            byte[] iv = Arrays.copyOf(data, IV_LENGTH);
            byte[] decrypted = cipher(Cipher.DECRYPT_MODE, key, iv).doFinal(data, IV_LENGTH, data.length - IV_LENGTH);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new IOException("the encrypted value is not valid, or was encrypted with another key", e);
        }
    }

    private static Cipher cipher(int mode, SecretKey key, byte[] iv) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        return cipher;
    }

}
