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
package org.apache.karaf.features.internal.service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Hashtable;

import org.apache.felix.utils.properties.TypedProperties;
import org.apache.karaf.features.internal.model.Config;
import org.apache.karaf.features.internal.model.Feature;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class FeatureConfigFileTest {

    @Rule
    public TemporaryFolder etc = new TemporaryFolder();

    private String previousEtc;
    private final ConfigurationAdmin admin = createNiceMock(ConfigurationAdmin.class);
    private final Configuration configuration = createNiceMock(Configuration.class);

    @Before
    public void setUp() {
        previousEtc = System.getProperty("karaf.etc");
        System.setProperty("karaf.etc", etc.getRoot().getPath());
    }

    @After
    public void tearDown() {
        if (previousEtc == null) {
            System.clearProperty("karaf.etc");
        } else {
            System.setProperty("karaf.etc", previousEtc);
        }
    }

    private void install(String value, boolean append) throws Exception {
        Config config = new Config();
        config.setName("my.pid");
        config.setValue(value);
        config.setAppend(append);
        Feature feature = new Feature("test");
        feature.getConfig().add(config);
        new FeatureConfigInstaller(admin, true).installFeatureConfigs(feature);
    }

    @Test
    public void createJsonFile() throws Exception {
        expect(admin.getConfiguration("my.pid", null)).andReturn(configuration);
        replay(admin, configuration);
        install("{ \"one\": \"1\" }", false);
        assertArrayEquals(new String[] { "my.pid.json" }, etc.getRoot().list());
        assertTrue(Files.readString(etc.getRoot().toPath().resolve("my.pid.json")).contains("\"one\""));
        assertFilesAreClosed();
    }

    @Test
    public void appendToJsonFile() throws Exception {
        File file = etc.newFile("my.pid.json");
        Files.writeString(file.toPath(), "{ \"password\": \"$[secret:x]\" }");
        Hashtable<String, Object> stored = new Hashtable<>();
        stored.put("password", "$[secret:x]");
        expect(admin.listConfigurations("(service.pid=my.pid)")).andReturn(new Configuration[] { configuration }).anyTimes();
        expect(configuration.getProperties()).andReturn(stored).anyTimes();
        expect(configuration.getProcessedProperties(anyObject())).andReturn(new Hashtable<>()).anyTimes();
        replay(admin, configuration);
        install("{ \"one\": \"1\" }", true);
        assertArrayEquals(new String[] { "my.pid.json" }, etc.getRoot().list());
        String content = Files.readString(file.toPath());
        assertTrue(content, content.contains("\"one\"") && content.contains("$[secret:x]"));
        assertFilesAreClosed();
    }

    @Test
    public void noTemporaryFileIsLeftAfterAFailure() throws Exception {
        // a directory that is not empty can't be replaced by a file
        File target = etc.newFolder("target.cfg");
        Files.createFile(target.toPath().resolve("file"));
        TypedProperties properties = new TypedProperties();
        properties.put("one", "1");
        for (boolean json : new boolean[] { true, false }) {
            assertThrows(IOException.class, () -> FeatureConfigInstaller.writeConfigFile(properties, target, json));
            assertArrayEquals(new String[] { "target.cfg" }, etc.getRoot().list());
        }
    }

    /**
     * Check that no file of the etc folder is still open, where the system lists the open files.
     */
    private void assertFilesAreClosed() throws IOException {
        Path descriptors = Paths.get("/proc/self/fd");
        if (Files.isDirectory(descriptors)) {
            String folder = etc.getRoot().toPath().toRealPath().toString();
            for (String descriptor : descriptors.toFile().list()) {
                Path link = descriptors.resolve(descriptor);
                if (Files.isSymbolicLink(link)) {
                    String file = Files.readSymbolicLink(link).toString();
                    assertFalse(file, file.startsWith(folder));
                }
            }
        }
    }

}
