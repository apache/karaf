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
package org.apache.karaf.config.core;

import java.io.File;
import java.io.IOException;

/**
 * Encrypts configuration values. The encrypted values are decrypted when a configuration is given to the bundle
 * using it. They stay encrypted in the configuration files and in ConfigAdmin.
 */
public interface ConfigEncryption {

    /**
     * Create the key file, with a new key.
     *
     * @return the key file.
     * @throws IOException if the key file already exists, or can't be written.
     */
    File createKey() throws IOException;

    /**
     * Add a new key to the key file, and use it to encrypt values from now on. The previous keys are kept, to decrypt
     * the existing values.
     *
     * @return the key file.
     * @throws IOException if there is no key file, or if it can't be written.
     */
    File rotateKey() throws IOException;

    /**
     * Encrypt a value with the current key.
     *
     * @param value the value to encrypt.
     * @return the text to use as the value of a configuration property.
     * @throws IOException if there is no key file, or if it can't be read.
     */
    String encrypt(String value) throws IOException;

}
