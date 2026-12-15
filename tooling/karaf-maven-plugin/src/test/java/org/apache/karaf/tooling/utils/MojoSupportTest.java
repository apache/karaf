/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.karaf.tooling.utils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Dictionary;
import java.util.Hashtable;

import org.apache.karaf.features.spi.MavenResolver;
import org.apache.karaf.features.spi.MavenResolverFactory;
import org.apache.karaf.features.spi.MavenResolvers;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The assembly is resolved by pax-url-aether, which must use the mirrors of the settings file given with
 * <code>mvn -s</code>, not those of <code>~/.m2/settings.xml</code>. Otherwise an offline build looks for
 * repository ids that do not match the ones Maven recorded in <code>_remote.repositories</code>.
 */
public class MojoSupportTest {

    private static final String SETTINGS_PROPERTY = "org.ops4j.pax.url.mvn.settings";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String userHome;
    private String settings;
    private File localRepository;
    private File artifact;
    private File ciSettings;

    @Before
    public void setUp() throws IOException {
        userHome = System.getProperty("user.home");
        settings = System.getProperty(SETTINGS_PROPERTY);
        System.clearProperty(SETTINGS_PROPERTY);

        // ~/.m2/settings.xml mirrors everything to "home"
        File home = tmp.newFolder("home");
        writeSettings(new File(home, ".m2/settings.xml"), "home");
        System.setProperty("user.home", home.getPath());

        // the settings file given with -s mirrors everything to "ci"
        ciSettings = writeSettings(new File(tmp.getRoot(), "ci.xml"), "ci");

        // an artifact that Maven downloaded with -s ci.xml
        localRepository = tmp.newFolder("repository");
        File dir = new File(localRepository, "org/example/demo/1.0");
        artifact = write(new File(dir, "demo-1.0.jar"), "demo");
        write(new File(dir, "_remote.repositories"), "demo-1.0.jar>ci=\n");
    }

    @After
    public void tearDown() {
        System.setProperty("user.home", userHome);
        if (settings == null) {
            System.clearProperty(SETTINGS_PROPERTY);
        } else {
            System.setProperty(SETTINGS_PROPERTY, settings);
        }
    }

    @Test
    public void testOfflineResolverUsesMavenSettingsFile() throws IOException {
        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        request.setUserSettingsFile(ciSettings);
        MavenSession session = createMock(MavenSession.class);
        expect(session.getRequest()).andReturn(request).anyTimes();
        replay(session);

        new MojoSupport() {
            @Override
            public void execute() {
            }
        }.setMavenSession(session);

        assertEquals(ciSettings.getPath(), System.getProperty(SETTINGS_PROPERTY));
        assertEquals(artifact.getCanonicalFile(), createResolver().resolve("mvn:org.example/demo/1.0").getCanonicalFile());
    }

    /**
     * Without the system property, pax-url-aether takes the mirrors of <code>~/.m2/settings.xml</code>.
     */
    @Test
    public void testOfflineResolverWithoutMavenSettingsFile() {
        try {
            createResolver().resolve("mvn:org.example/demo/1.0");
            fail("The artifact must not resolve with the mirror of ~/.m2/settings.xml");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Cannot access home")
                    && e.getMessage().contains("offline mode"));
        }
    }

    /**
     * Creates the resolver the same way as the assembly <code>Builder</code>, with the same configuration keys.
     */
    private MavenResolver createResolver() {
        MavenResolverFactory factory = MavenResolvers.factory();
        String pid = factory.getConfigurationPid();
        Dictionary<String, String> props = new Hashtable<>();
        props.put(pid + ".offline", "true");
        props.put(pid + ".localRepository", localRepository.getPath());
        props.put(pid + ".repositories", "https://repo.maven.apache.org/maven2@id=ci");
        return factory.create(props, pid);
    }

    private static File writeSettings(File file, String mirrorId) throws IOException {
        return write(file, "<settings><mirrors><mirror>"
                + "<id>" + mirrorId + "</id><mirrorOf>*</mirrorOf><url>https://repo.maven.apache.org/maven2</url>"
                + "</mirror></mirrors></settings>");
    }

    private static File write(File file, String content) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

}
