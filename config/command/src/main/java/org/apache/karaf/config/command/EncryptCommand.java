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

import org.apache.karaf.config.core.ConfigEncryption;
import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Argument;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.apache.karaf.shell.api.console.Session;
import org.apache.karaf.shell.support.CommandException;

@Command(scope = "config", name = "encrypt", description = "Encrypts a value, to use it in a configuration file.")
@Service
public class EncryptCommand implements Action {

    @Argument(index = 0, name = "value", description = "The value to encrypt. If missing, the command asks for it, so that it is not kept in the shell history", required = false, multiValued = false)
    String value;

    @Reference
    ConfigEncryption encryption;

    @Reference
    Session session;

    @Override
    public Object execute() throws Exception {
        System.out.println(encryption.encrypt(value != null ? value : readValue(session)));
        return null;
    }

    static String readValue(Session session) throws Exception {
        String value;
        try {
            value = session.readLine("Value: ", '*');
        } catch (UnsupportedOperationException e) {
            throw new CommandException("No terminal to ask for the value: give it as an argument");
        }
        if (value == null) {
            throw new CommandException("No value to encrypt");
        }
        return value;
    }

}
