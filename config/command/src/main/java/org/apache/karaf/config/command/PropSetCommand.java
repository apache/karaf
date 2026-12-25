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

import org.apache.karaf.config.command.completers.ConfigurationPropertyCompleter;
import org.apache.felix.utils.properties.TypedProperties;
import org.apache.karaf.config.core.ConfigEncryption;
import org.apache.karaf.shell.api.action.Argument;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.Completion;
import org.apache.karaf.shell.api.action.Option;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.apache.karaf.shell.support.CommandException;

@Command(scope = "config", name = "property-set", description = "Sets a property in the currently edited configuration.")
@Service
public class PropSetCommand extends ConfigPropertyCommandSupport {

    @Argument(index = 0, name = "property", description = "The name of the property to set", required = true, multiValued = false)
    @Completion(ConfigurationPropertyCompleter.class)
    String prop;

    @Argument(index = 1, name = "value", description = "The value of the property. It can only be missing with --encrypt: the command then asks for it, so that it is not kept in the shell history", required = false, multiValued = false)
    Object value;

    @Option(name = "-e", aliases = "--encrypt", description = "Encrypt the value", required = false, multiValued = false)
    boolean encrypt;

    @Reference
    ConfigEncryption encryption;

    @Override
    public void propertyAction(TypedProperties props) throws Exception {
        if (encrypt) {
            props.put(prop, encryption.encrypt(value != null ? value.toString() : EncryptCommand.readValue(session)));
        } else if (value != null) {
            props.put(prop, value);
        } else {
            throw new CommandException("Argument value is required");
        }
    }

}
