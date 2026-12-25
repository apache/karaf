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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Hashtable;

import org.apache.karaf.config.core.impl.ConfigRepositoryImpl;
import org.junit.Test;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ListCommandTest {

    @Test
    public void storedValuesAreDisplayed() throws Exception {
        Hashtable<String, Object> stored = new Hashtable<>();
        stored.put("password", "$[secret:db.password]");
        Hashtable<String, Object> processed = new Hashtable<>();
        processed.put("password", "cleartext");
        Configuration config = createNiceMock(Configuration.class);
        expect(config.getPid()).andReturn("my.pid").anyTimes();
        expect(config.getProperties()).andReturn(stored).anyTimes();
        expect(config.getProcessedProperties(anyObject())).andReturn(processed).anyTimes();
        ConfigurationAdmin admin = createNiceMock(ConfigurationAdmin.class);
        expect(admin.listConfigurations(null)).andReturn(new Configuration[] { config });
        replay(config, admin);

        ListCommand command = new ListCommand();
        command.setConfigRepository(new ConfigRepositoryImpl(admin));
        PrintStream previous = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true));
        try {
            command.execute();
        } finally {
            System.setOut(previous);
        }

        assertTrue(out.toString().contains("password = $[secret:db.password]"));
        assertFalse(out.toString().contains("cleartext"));
    }

}
