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
package org.apache.karaf.instance.core.internal;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import org.apache.karaf.instance.core.Instance;
import org.apache.karaf.instance.core.InstanceSettings;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.rules.TestName;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class InstanceServiceImplTest {

    @Rule
    public TestName name = new TestName();

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @BeforeClass
    public static void setUpClass() throws Exception {
        String buildDirectory = ClassLoader.getSystemResource("etc/startup.properties").getFile()
                .replace("startup.properties", "");
        System.setProperty("karaf.etc", buildDirectory);
    }

    @Test
    public void testHandleFeatures() throws Exception {
        InstanceServiceImpl as = new InstanceServiceImpl();

        File f = tempFolder.newFile(getName() + ".test");
        Properties p = new Properties();
        p.put("featuresBoot", "abc,def ");
        p.put("featuresRepositories", "somescheme://xyz");
        try (OutputStream os = new FileOutputStream(f)) {
            p.store(os, "Test comment");
        }

        InstanceSettings s = new InstanceSettings(8122, 1122, 44444, null, null, null,
            Collections.singletonList("test"));
        as.addFeaturesFromSettings(f, s);

        Properties p2 = new Properties();
        try (InputStream is = new FileInputStream(f)) {
            p2.load(is);
        }
        assertEquals(2, p2.size());
        assertEquals("abc,def,test", p2.get("featuresBoot"));
        assertEquals("somescheme://xyz", p2.get("featuresRepositories"));
    }

    @Test
    public void testConfigurationFiles() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        Instance instance = service.createInstance(getName(), settings, true);

        assertFileExists(instance.getLocation(), "etc/config.properties");
        assertFileExists(instance.getLocation(), "etc/users.properties");
        assertFileExists(instance.getLocation(), "etc/startup.properties");

        assertFileExists(instance.getLocation(), "etc/java.util.logging.properties");
        assertFileExists(instance.getLocation(), "etc/org.apache.karaf.features.cfg");
        assertFileExists(instance.getLocation(), "etc/org.apache.karaf.shell.cfg");
        assertFileExists(instance.getLocation(), "etc/org.apache.karaf.management.cfg");
        assertFileExists(instance.getLocation(), "etc/org.ops4j.pax.logging.cfg");
        assertFileExists(instance.getLocation(), "etc/org.ops4j.pax.url.mvn.cfg");
        assertFalse(new File(instance.getLocation(), "etc/org.apache.karaf.logging.cfg").exists());

        // files aligned with the root instance
        assertFileExists(instance.getLocation(), "etc/org.apache.karaf.url.mvn.cfg");
        assertFileExists(instance.getLocation(), "etc/org.apache.karaf.features.xml");
        assertFileExists(instance.getLocation(), "etc/versions.properties");
    }

    @Test
    public void testKarafLoggingConfigurationFile() throws Exception {
        // Apache Karaf Light root instance, using the Karaf logging service instead of Pax Logging
        File rootEtc = tempFolder.newFolder("etc");
        Files.write(new File(rootEtc, "startup.properties").toPath(),
                "mvn\\:org.apache.karaf.services/org.apache.karaf.services.logging/4.5.0 = 8\n".getBytes(StandardCharsets.UTF_8));
        String karafEtc = System.getProperty("karaf.etc");
        System.setProperty("karaf.etc", rootEtc.getPath());
        try {
            InstanceServiceImpl service = new InstanceServiceImpl();
            service.setStorageLocation(tempFolder.newFolder("instances"));

            InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
            Instance instance = service.createInstance(getName(), settings, true);

            File loggingCfg = new File(instance.getLocation(), "etc/org.apache.karaf.logging.cfg");
            assertTrue(loggingCfg.exists());
            assertTrue(new String(Files.readAllBytes(loggingCfg.toPath()), StandardCharsets.UTF_8).contains("level = INFO"));
            assertFalse(new File(instance.getLocation(), "etc/org.ops4j.pax.logging.cfg").exists());
            assertFalse(new File(instance.getLocation(), "etc/org.apache.karaf.log.cfg").exists());
        } finally {
            System.setProperty("karaf.etc", karafEtc);
        }
    }

    @Test
    public void testKarafUrlConfigurationFile() throws Exception {
        // Apache Karaf Light root instance, using the Karaf URL service instead of Pax URL
        File rootEtc = tempFolder.newFolder("etc");
        Files.write(new File(rootEtc, "startup.properties").toPath(),
                "mvn\\:org.apache.karaf.services/org.apache.karaf.services.url/4.5.0 = 5\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(rootEtc, "org.apache.karaf.url.mvn.cfg").toPath(),
                "org.apache.karaf.url.mvn.localRepository = /data/m2\n".getBytes(StandardCharsets.UTF_8));
        String karafEtc = System.getProperty("karaf.etc");
        System.setProperty("karaf.etc", rootEtc.getPath());
        try {
            InstanceServiceImpl service = new InstanceServiceImpl();
            service.setStorageLocation(tempFolder.newFolder("instances"));

            InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
            Instance instance = service.createInstance(getName(), settings, true);

            assertFileExists(instance.getLocation(), "etc/org.apache.karaf.url.mvn.cfg");
            // bundle:watch would use a Pax URL configuration
            assertFalse(new File(instance.getLocation(), "etc/org.ops4j.pax.url.mvn.cfg").exists());
        } finally {
            System.setProperty("karaf.etc", karafEtc);
        }
    }

    @Test
    public void testTextResources() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));
        Map<String, URL> textResources = new HashMap<>();
        textResources.put("etc/myresource", getClass().getClassLoader().getResource("myresource"));

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null, null, textResources, new HashMap<>());
        Instance instance = service.createInstance(getName(), settings, false);

        assertFileExists(instance.getLocation(), "etc/myresource");
    }

    /**
     * <p>
     * Test the renaming of an existing instance.
     * </p>
     */
    @Test
    public void testRenameInstance() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        service.createInstance(getName(), settings, true);

        service.renameInstance(getName(), getName() + "b", true);
        assertNotNull(service.getInstance(getName() + "b"));
    }

    /**
     * <p>
     * Test the renaming of an existing instance.
     * </p>
     */
    @Test
    public void testToSimulateRenameInstanceByExternalProcess() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        File storageLocation = tempFolder.newFolder("instances");
        service.setStorageLocation(storageLocation);

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        service.createInstance(getName(), settings, true);
        
        //to simulate the scenario that the instance name get changed by 
        //external process, likely the admin command CLI tool, which cause
        //the instance storage file get updated, the AdminService should be 
        //able to reload the storage file before check any status for the 
        //instance
        
        File storageFile = new File(storageLocation, InstanceServiceImpl.STORAGE_FILE);
        assertTrue(storageFile.isFile());
        Properties storage = loadStorage(storageFile);
        storage.setProperty("item.0.name", getName() + "b");
        saveStorage(storage, storageFile, "testToSimulateRenameInstanceByExternalProcess");
        
        assertNotNull(service.getInstance(getName() + "b"));
    }

    @Test
    public void testSshPortChange() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        File storageLocation = tempFolder.newFolder("instances");
        service.setStorageLocation(storageLocation);

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        service.createInstance(getName(), settings, true);

        service.changeInstanceSshPort(getName(), 9999);

        File shellCfg = new File(new File(new File(storageLocation, getName()), "etc"), "org.apache.karaf.shell.cfg");
        Properties props = new Properties();
        props.load(new FileInputStream(shellCfg));
        assertEquals("9999", props.get("sshPort"));
    }

    @Test
    public void testCreateInstanceRejectsUnsafeName() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));

        for (String unsafe : new String[] { "x$(id)", "x`id`", "x;id", "x id", "..", "-x" }) {
            InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, null, null, null, null);
            assertThrows(IllegalArgumentException.class, () -> service.createInstance(unsafe, settings, false));
            assertNull(service.getInstance(unsafe));
        }
    }

    @Test
    public void testCreateInstanceRejectsUnsafeLocation() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));

        for (String unsafe : new String[] { "x$(id)", "x`id`", "x\"y", "x&id", "x|id" }) {
            InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, unsafe, null, null, null);
            assertThrows(IllegalArgumentException.class, () -> service.createInstance(getName(), settings, false));
        }
        assertNull(service.getInstance(getName()));
    }

    @Test
    public void testCloneAndRenameInstanceRejectUnsafeNameAndLocation() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        service.setStorageLocation(tempFolder.newFolder("instances"));

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        service.createInstance(getName(), settings, false);

        assertThrows(IllegalArgumentException.class, () -> service.renameInstance(getName(), "x$(id)", false));
        assertThrows(IllegalArgumentException.class, () -> service.cloneInstance(getName(), "x$(id)",
                new InstanceSettings(8123, 1123, 44445, null, null, null, null), false));
        assertThrows(IllegalArgumentException.class, () -> service.cloneInstance(getName(), getName() + "b",
                new InstanceSettings(8123, 1123, 44445, "x$(id)", null, null, null), false));
        assertNotNull(service.getInstance(getName()));
        assertNull(service.getInstance(getName() + "b"));
    }

    @Test
    public void testStartInstanceRejectsUnsafeStoredLocation() throws Exception {
        InstanceServiceImpl service = new InstanceServiceImpl();
        File storageLocation = tempFolder.newFolder("instances");
        service.setStorageLocation(storageLocation);

        InstanceSettings settings = new InstanceSettings(8122, 1122, 44444, getName(), null, null, null);
        service.createInstance(getName(), settings, false);

        // simulate an instance registered (e.g. by an older version) with a location that is unsafe in a shell
        File storageFile = new File(storageLocation, InstanceServiceImpl.STORAGE_FILE);
        Properties storage = loadStorage(storageFile);
        storage.setProperty("item.0.loc", new File(storageLocation, "x$(id)").getPath());
        saveStorage(storage, storageFile, "testStartInstanceRejectsUnsafeStoredLocation");

        assertThrows(IllegalArgumentException.class, () -> service.startInstance(getName(), null));
    }

    @Test
    public void testCreateTmpDir() throws Exception {
        File location = tempFolder.newFolder("instance");
        File tmpDir = new File(new File(location, "data"), "tmp");
        assertFalse(tmpDir.exists());

        assertEquals(tmpDir.getCanonicalFile(), InstanceServiceImpl.createTmpDir(location));
        assertTrue(tmpDir.isDirectory());

        // an existing tmp directory is kept as is
        File marker = new File(tmpDir, "marker");
        assertTrue(marker.createNewFile());
        assertEquals(tmpDir.getCanonicalFile(), InstanceServiceImpl.createTmpDir(location));
        assertTrue(marker.exists());
    }

    @Test
    public void testBuildRestartClasspathFallsBackToKarafLogging() throws Exception {
        File karafHome = tempFolder.newFolder("karaf-home");
        createDummyJar(karafHome, "org.apache.karaf.instance", "org.apache.karaf.instance.core", "4.5.0");
        createDummyJar(karafHome, "org.apache.karaf.shell", "org.apache.karaf.shell.core", "4.5.0");
        createDummyJar(karafHome, "org.apache.karaf.services", "org.apache.karaf.services.logging", "4.5.0");
        createDummyJar(karafHome, "org.jline", "jline", "4.6.0");

        String prevKarafHome = System.getProperty("karaf.home");
        System.setProperty("karaf.home", karafHome.getPath());
        try {
            String classpath = InstanceServiceImpl.buildRestartClasspath();
            assertTrue(classpath.contains("org.apache.karaf.services.logging-4.5.0.jar"));
            assertFalse(classpath.contains("pax-logging-api"));

            createDummyJar(karafHome, "org.ops4j.pax.logging", "pax-logging-api", "2.3.0");
            String paxClasspath = InstanceServiceImpl.buildRestartClasspath();
            assertTrue(paxClasspath.contains("pax-logging-api-2.3.0.jar"));
            assertFalse(paxClasspath.contains("org.apache.karaf.services.logging"));
        } finally {
            if (prevKarafHome != null) {
                System.setProperty("karaf.home", prevKarafHome);
            } else {
                System.clearProperty("karaf.home");
            }
        }
    }

    private static void createDummyJar(File karafHome, String groupId, String artifactId, String version) throws IOException {
        File dir = new File(karafHome, "system/" + groupId.replace('.', '/') + "/" + artifactId + "/" + version);
        assertTrue(dir.mkdirs() || dir.isDirectory());
        Files.createFile(new File(dir, artifactId + "-" + version + ".jar").toPath());
    }

    private String getName() {
        return name.getMethodName();
    }

    private static void saveStorage(Properties props, File location, String comment) throws IOException {
        try (OutputStream os = new FileOutputStream(location)) {
            props.store(os, comment);
        }
    }
    
    private static Properties loadStorage(File location) throws IOException {
        try (InputStream is = new FileInputStream(location)) {
            Properties props = new Properties();
            props.load(is);
            return props;
        }
    }

    private static void assertFileExists(String path, String name) throws IOException {
        File file = new File(path, name);
        assertTrue("Expected " + file.getCanonicalPath() + " to exist",
                   file.exists());
    }   
}
