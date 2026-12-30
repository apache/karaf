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
package org.apache.karaf.itests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.management.ObjectName;

import org.apache.karaf.jaas.boot.principal.RolePrincipal;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ops4j.pax.exam.junit.PaxExam;
import org.ops4j.pax.exam.spi.reactors.ExamReactorStrategy;
import org.ops4j.pax.exam.spi.reactors.PerClass;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ManagedService;

@RunWith(PaxExam.class)
@ExamReactorStrategy(PerClass.class)
public class ConfigEncryptionTest extends BaseTest {

    private static final RolePrincipal MANAGER = new RolePrincipal("manager");
    private static final RolePrincipal[] ADMIN = { new RolePrincipal("admin"), MANAGER, new RolePrincipal("viewer") };

    private Path etc;

    @Before
    public void createKey() throws Exception {
        etc = Paths.get(System.getProperty("karaf.etc"));
        if (!Files.exists(etc.resolve("encryption.key"))) {
            assertContains("Key created", executeCommand("config:key-create", ADMIN));
        }
    }

    private static String waitForPassword(BlockingQueue<Dictionary<String, ?>> updates, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        Object password = null;
        while (!expected.equals(password) && System.nanoTime() < deadline) {
            Dictionary<String, ?> update = updates.poll(1, TimeUnit.SECONDS);
            password = update != null ? update.get("password") : password;
        }
        return (String) password;
    }

    private ServiceRegistration<ManagedService> register(String pid, BlockingQueue<Dictionary<String, ?>> updates) {
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put(Constants.SERVICE_PID, pid);
        return bundleContext.registerService(ManagedService.class, update -> {
            if (update != null) {
                updates.add(update);
            }
        }, properties);
    }

    @Test
    public void setEncryptedProperty() throws Exception {
        BlockingQueue<Dictionary<String, ?>> updates = new LinkedBlockingQueue<>();
        ServiceRegistration<ManagedService> registration = register("encryption.test", updates);
        try {
            executeCommand("config:property-set -p encryption.test --encrypt password mysecret", ADMIN);
            assertEquals("mysecret", waitForPassword(updates, "mysecret"));

            // everything else gets the encrypted value
            Path file = etc.resolve("encryption.test.cfg");
            assertEncrypted(Files.readString(file));
            assertEncrypted(executeCommand("config:list \"(service.pid=encryption.test)\"", ADMIN));
            assertEncrypted(executeCommand("config:edit encryption.test; config:property-list; config:cancel", ADMIN));
            Map<?, ?> properties = (Map<?, ?>) ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("org.apache.karaf:type=config,name=root"), "listProperties",
                    new Object[] { "encryption.test" }, new String[] { String.class.getName() });
            assertEncrypted(String.valueOf(properties.get("password")));

            // still decrypted after a rotation, and an edit of another property
            assertContains("New key added", executeCommand("config:key-create --rotate", ADMIN));
            updates.clear();
            executeCommand("config:property-set -p encryption.test other value", ADMIN);
            assertEquals("mysecret", waitForPassword(updates, "mysecret"));
            assertEncrypted(Files.readString(file));
        } finally {
            registration.unregister();
        }
    }

    @Test
    public void editConfigurationWithoutFile() throws Exception {
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put("password", encrypt("mysecret"));
        Configuration configuration = configurationAdmin.getConfiguration("encryption.nofile", null);
        configuration.update(properties);
        assertEquals("mysecret", configuration.getProcessedProperties(null).get("password"));

        executeCommand("config:property-set -p encryption.nofile other value", ADMIN);
        assertEncrypted(Files.readString(etc.resolve("encryption.nofile.cfg")));
    }

    @Test
    public void jsonFileKeepsTheEncryptedValue() throws Exception {
        String encrypted = encrypt("mysecret");
        Path file = etc.resolve("encryption.json.cfg.json");
        BlockingQueue<Dictionary<String, ?>> updates = new LinkedBlockingQueue<>();
        ServiceRegistration<ManagedService> registration = register("encryption.json", updates);
        try {
            Files.writeString(file, "{\"password\": \"" + encrypted + "\"}");
            assertEquals("mysecret", waitForPassword(updates, "mysecret"));

            // the file is written back after an update of the configuration
            Configuration configuration = configurationAdmin.getConfiguration("encryption.json", null);
            Dictionary<String, Object> properties = configuration.getProperties();
            properties.put("other", "value");
            configuration.update(properties);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!Files.readString(file).contains("other") && System.nanoTime() < deadline) {
                Thread.sleep(100);
            }
            assertContains("other", Files.readString(file));
            assertContains(encrypted, Files.readString(file));
            assertEncrypted(Files.readString(file));
        } finally {
            registration.unregister();
        }
    }

    @Test
    public void commandRoles() throws Exception {
        RolePrincipal viewer = new RolePrincipal("viewer");
        assertEncrypted(executeCommand("config:encrypt mysecret", MANAGER));
        assertRejected("config:encrypt mysecret", viewer);
        assertRejected("config:key-create --rotate", MANAGER);
    }

    private void assertRejected(String command, RolePrincipal role) {
        String output;
        try {
            output = executeCommand(command, role);
        } catch (Exception e) {
            output = "";
        }
        assertFalse(output, output.contains("$[enc:") || output.contains("New key added"));
    }

    private String encrypt(String value) throws Exception {
        String output = executeCommand("config:encrypt " + value, ADMIN);
        return output.substring(output.indexOf("$[enc:"), output.indexOf(']') + 1);
    }

    private static void assertEncrypted(String text) {
        assertTrue(text, text.contains("$[enc:"));
        assertFalse(text, text.contains("mysecret"));
    }

}
