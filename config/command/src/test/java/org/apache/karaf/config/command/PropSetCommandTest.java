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
package org.apache.karaf.config.command;

import java.io.File;

import org.apache.felix.utils.properties.TypedProperties;
import org.apache.karaf.config.core.ConfigEncryption;
import org.apache.karaf.shell.support.CommandException;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PropSetCommandTest {

    private final TypedProperties props = new TypedProperties();
    private final PropSetCommand command = new PropSetCommand();
    private String typed;
    private boolean headless;

    @Before
    public void setUp() {
        command.prop = "password";
        command.encryption = new ConfigEncryption() {
            @Override
            public File createKey() {
                throw new UnsupportedOperationException();
            }

            @Override
            public File rotateKey() {
                throw new UnsupportedOperationException();
            }

            @Override
            public String encrypt(String value) {
                return "$[enc:" + value.length() + "]";
            }
        };
        MockCommandSession session = new MockCommandSession() {
            @Override
            public String readLine(String prompt, Character mask) {
                assertEquals(Character.valueOf('*'), mask);
                if (headless) {
                    throw new UnsupportedOperationException();
                }
                return typed;
            }
        };
        session.put(ConfigCommandSupport.PROPERTY_CONFIG_PROPS, props);
        command.setSession(session);
    }

    @Test
    public void setValue() throws Exception {
        command.value = "secret";
        command.execute();
        assertEquals("secret", props.get("password"));
    }

    @Test
    public void setEncryptedValue() throws Exception {
        command.encrypt = true;
        command.value = "secret";
        command.execute();
        assertEquals("$[enc:6]", props.get("password"));
    }

    @Test
    public void askForTheValueToEncrypt() throws Exception {
        command.encrypt = true;
        typed = "typed";
        command.execute();
        assertEquals("$[enc:5]", props.get("password"));
        typed = null;
        assertThrows(CommandException.class, command::execute);
    }

    @Test
    public void valueIsRequiredWithoutTerminal() {
        command.encrypt = true;
        headless = true;
        CommandException e = assertThrows(CommandException.class, command::execute);
        assertTrue(e.getMessage(), e.getMessage().contains("give it as an argument"));
        assertEquals(0, props.size());
    }

    @Test
    public void valueIsRequiredWithoutEncryption() {
        assertThrows(CommandException.class, command::execute);
        assertEquals(0, props.size());
    }

}
