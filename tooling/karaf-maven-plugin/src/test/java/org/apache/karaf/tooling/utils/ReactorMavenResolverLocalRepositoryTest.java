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
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.internal.impl.DefaultLocalPathComposer;
import org.eclipse.aether.internal.impl.DefaultLocalPathPrefixComposerFactory;
import org.eclipse.aether.internal.impl.DefaultTrackingFileManager;
import org.eclipse.aether.internal.impl.EnhancedLocalRepositoryManagerFactory;
import org.eclipse.aether.repository.LocalArtifactRegistration;
import org.eclipse.aether.repository.LocalArtifactRequest;
import org.eclipse.aether.repository.LocalArtifactResult;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.LocalRepositoryManager;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.ops4j.pax.url.mvn.MavenResolver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Checks {@link ReactorMavenResolver} against the real Maven Resolver enhanced local repository manager, with the
 * split local repository layouts of KARAF-7667 and with a tail local repository ({@code maven.repo.local.tail}).
 */
public class ReactorMavenResolverLocalRepositoryTest {

    private static final RemoteRepository CENTRAL =
            new RemoteRepository.Builder("central", "default", "https://repo.maven.apache.org/maven2").build();

    private static final List<RemoteRepository> REPOSITORIES = Collections.singletonList(CENTRAL);

    private static final String SPLIT_PREFIX = "aether.enhancedLocalRepository.";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final FailingFallback fallback = new FailingFallback();

    @Test
    public void testSplitRepository() throws Exception {
        DefaultRepositorySystemSession session = splitSession();
        File installed = install(session);

        assertTrue(installed.getPath(), installed.getPath().replace('\\', '/')
                .contains("/installed/snapshots/org/example/foo/1.0-SNAPSHOT/"));
        assertEquals(installed, resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
    }

    /**
     * The split layout is also found when the project has no remote repositories.
     */
    @Test
    public void testSplitRepositoryWithoutRemoteRepositories() throws Exception {
        DefaultRepositorySystemSession session = splitSession();
        File installed = install(session);

        ReactorMavenResolver resolver = new ReactorMavenResolver(null, session, Collections.emptyList(),
                fallback.resolver());
        assertEquals(installed, resolver.resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
    }

    @Test
    public void testSplitRepositoryWithPrefixes() throws Exception {
        DefaultRepositorySystemSession session = splitSession(
                "localPrefix", "mine", "snapshotsPrefix", "snaps");
        File installed = install(session);

        assertTrue(installed.getPath(), installed.getPath().replace('\\', '/')
                .contains("/mine/snaps/org/example/foo/1.0-SNAPSHOT/"));
        assertEquals(installed, resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
    }

    @Test
    public void testCachedReleaseInSplitRepository() throws Exception {
        DefaultRepositorySystemSession session = splitSession();
        LocalRepositoryManager lrm = session.getLocalRepositoryManager();
        Artifact artifact = new DefaultArtifact("org.example", "bar", "jar", "1.0");
        Path path = path(lrm, lrm.getPathForRemoteArtifact(artifact, CENTRAL, ""));
        write(path);
        lrm.add(session, new LocalArtifactRegistration(artifact, CENTRAL, Collections.singleton("")));

        assertTrue(path.toString(), path.toString().replace('\\', '/').contains("/cached/"));
        assertEquals(path.toFile(), resolver(session).resolve("mvn:org.example/bar/1.0"));
    }

    /**
     * Version ranges and the LATEST and RELEASE keywords have no file of their own in the local repository, so they
     * are left to the fallback resolver.
     */
    @Test
    public void testVersionRangesAndKeywords() throws Exception {
        DefaultRepositorySystemSession session = splitSession();
        install(session);
        ReactorMavenResolver resolver = resolver(session);

        for (String url : new String[] { "mvn:org.example/foo/[1.0,2.0)", "mvn:org.example/foo/LATEST",
                "mvn:org.example/foo/RELEASE" }) {
            try {
                resolver.resolve(url);
                fail(url + " should be left to the fallback resolver");
            } catch (IOException expected) {
                // expected
            }
        }
        assertEquals(3, fallback.calls);
    }

    /**
     * A SNAPSHOT that Maven downloaded is only taken from the split repository when Maven runs offline.
     */
    @Test
    public void testDownloadedSnapshotInSplitRepository() throws Exception {
        DefaultRepositorySystemSession session = splitSession();
        File copy = download(session);

        assertTrue(copy.getPath(), copy.getPath().replace('\\', '/').contains("/cached/"));
        assertDownloadedSnapshot(session, copy);
    }

    /**
     * A SNAPSHOT that Maven downloaded is only taken from the default repository when Maven runs offline.
     */
    @Test
    public void testDownloadedSnapshotInDefaultRepository() throws Exception {
        DefaultRepositorySystemSession session = session();
        assertDownloadedSnapshot(session, download(session));
    }

    /**
     * When online, an installed SNAPSHOT is left to the fallback resolver, which reads the default layout itself and
     * applies its update policy.
     */
    @Test
    public void testInstalledSnapshotInDefaultRepository() throws Exception {
        DefaultRepositorySystemSession session = session();
        File installed = install(session);

        try {
            resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT");
            fail("An installed SNAPSHOT in the default layout should be left to the fallback resolver when online");
        } catch (IOException expected) {
            // expected
        }
        assertEquals(1, fallback.calls);

        session.setOffline(true);
        assertEquals(installed, resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
    }

    /**
     * A SNAPSHOT installed in a tail repository is taken from there, as the fallback resolver only reads the head
     * repository.
     */
    @Test
    public void testInstalledSnapshotInTailRepository() throws Exception {
        for (DefaultRepositorySystemSession session : Arrays.asList(session(), splitSession())) {
            File installed = install(session);
            addHead(session);

            assertEquals(installed, resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
            assertEquals(0, fallback.calls);
        }
    }

    /**
     * A SNAPSHOT that Maven downloaded into a tail repository is only taken from there when Maven runs offline.
     */
    @Test
    public void testDownloadedSnapshotInTailRepository() throws Exception {
        DefaultRepositorySystemSession session = session();
        File copy = download(session);
        addHead(session);

        assertDownloadedSnapshot(session, copy);
    }

    /**
     * Recent Maven Resolver versions register the base version copy of a downloaded SNAPSHOT.
     */
    @Test
    public void testRegisteredSnapshotCopyInTailRepository() throws Exception {
        DefaultRepositorySystemSession session = session();
        File copy = download(session);
        session.getLocalRepositoryManager().add(session, new LocalArtifactRegistration(
                new DefaultArtifact("org.example", "baz", "jar", "1.0-SNAPSHOT"), CENTRAL, Collections.singleton("")));
        addHead(session);

        assertDownloadedSnapshot(session, copy);
    }

    /**
     * The timestamped file of another artifact in the same directory does not make an installed SNAPSHOT a downloaded
     * one.
     */
    @Test
    public void testInstalledSnapshotNextToDownloadedClassifier() throws Exception {
        DefaultRepositorySystemSession session = session();
        File installed = install(session);
        write(installed.toPath().resolveSibling("foo-1.0-20240101.120000-1-sources.jar"));
        addHead(session);

        assertEquals(installed, resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT"));
        assertEquals(0, fallback.calls);

        write(installed.toPath().resolveSibling("foo-1.0-20240101.120000-1.jar"));
        try {
            resolver(session).resolve("mvn:org.example/foo/1.0-SNAPSHOT");
            fail("A SNAPSHOT that was also downloaded should be left to the fallback resolver when online");
        } catch (IOException expected) {
            // expected
        }
        assertEquals(1, fallback.calls);
    }

    private void assertDownloadedSnapshot(DefaultRepositorySystemSession session, File copy) throws IOException {
        try {
            resolver(session).resolve("mvn:org.example/baz/1.0-SNAPSHOT");
            fail("A downloaded SNAPSHOT should be left to the fallback resolver when online");
        } catch (IOException expected) {
            // expected
        }
        assertEquals(1, fallback.calls);

        session.setOffline(true);
        assertEquals(copy, resolver(session).resolve("mvn:org.example/baz/1.0-SNAPSHOT"));
    }

    /**
     * For a repository manager, Maven Resolver tracks the request context, and Maven uses "project" for the
     * dependencies of a project.
     */
    @Test
    public void testCachedReleaseFromRepositoryManager() throws Exception {
        RemoteRepository mirror = new RemoteRepository.Builder("mirror", "default", "https://repo.example.org/maven2")
                .setRepositoryManager(true).build();
        DefaultRepositorySystemSession session = splitSession();
        LocalRepositoryManager lrm = session.getLocalRepositoryManager();
        Artifact artifact = new DefaultArtifact("org.example", "bar", "jar", "1.0");
        Path path = path(lrm, lrm.getPathForRemoteArtifact(artifact, mirror, "project"));
        write(path);
        lrm.add(session, new LocalArtifactRegistration(artifact, mirror, Collections.singleton("project")));

        ReactorMavenResolver resolver = new ReactorMavenResolver(null, session, Collections.singletonList(mirror),
                fallback.resolver());
        assertEquals(path.toFile(), resolver.resolve("mvn:org.example/bar/1.0"));
    }

    /**
     * Returns a session with a split local repository. Maven Resolver 1.8 only has the
     * {@code aether.enhancedLocalRepository.*} property names.
     *
     * @param properties more property names (without the prefix) and values, set before the manager is created
     */
    private DefaultRepositorySystemSession splitSession(String... properties) throws Exception {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession();
        session.setConfigProperty(SPLIT_PREFIX + "split", "true");
        session.setConfigProperty(SPLIT_PREFIX + "splitLocal", "true");
        for (int i = 0; i < properties.length; i += 2) {
            session.setConfigProperty(SPLIT_PREFIX + properties[i], properties[i + 1]);
        }
        return withLocalRepository(session);
    }

    /**
     * Returns a session with the default (not split) layout of the enhanced local repository.
     */
    private DefaultRepositorySystemSession session() throws Exception {
        return withLocalRepository(new DefaultRepositorySystemSession());
    }

    /**
     * Puts an empty head repository in front of the local repository of the session, which becomes the tail. Maven
     * Resolver 1.8 has no {@code ChainedLocalRepositoryManager}, so this does the same for artifacts: every file of the
     * tail is available, and everything else comes from the head.
     */
    private void addHead(DefaultRepositorySystemSession session) throws Exception {
        LocalRepositoryManager tail = session.getLocalRepositoryManager();
        LocalRepositoryManager head = withLocalRepository(session).getLocalRepositoryManager();
        session.setLocalRepositoryManager((LocalRepositoryManager) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { LocalRepositoryManager.class }, (proxy, method, args) -> {
                    Object result = method.invoke(head, args);
                    if (result instanceof LocalArtifactResult && !((LocalArtifactResult) result).isAvailable()) {
                        LocalArtifactResult inTail = tail.find(session, (LocalArtifactRequest) args[1]);
                        return inTail.getFile() != null ? inTail.setAvailable(true) : result;
                    }
                    return result;
                }));
    }

    private DefaultRepositorySystemSession withLocalRepository(DefaultRepositorySystemSession session)
            throws Exception {
        EnhancedLocalRepositoryManagerFactory factory = new EnhancedLocalRepositoryManagerFactory(
                new DefaultLocalPathComposer(), new DefaultTrackingFileManager(),
                new DefaultLocalPathPrefixComposerFactory());
        session.setLocalRepositoryManager(factory.newInstance(session, new LocalRepository(tmp.newFolder())));
        return session;
    }

    /**
     * Installs org.example:foo:1.0-SNAPSHOT the way the Maven install goal does.
     */
    private File install(DefaultRepositorySystemSession session) throws IOException {
        LocalRepositoryManager lrm = session.getLocalRepositoryManager();
        Artifact artifact = new DefaultArtifact("org.example", "foo", "jar", "1.0-SNAPSHOT");
        Path path = path(lrm, lrm.getPathForLocalArtifact(artifact));
        write(path);
        lrm.add(session, new LocalArtifactRegistration(artifact));
        return path.toFile();
    }

    /**
     * Downloads org.example:baz:1.0-SNAPSHOT the way Maven Resolver does: it registers the timestamped file, then
     * copies it to the base version (snapshot normalization), which is not registered.
     *
     * @return the copy with the base version
     */
    private File download(DefaultRepositorySystemSession session) throws IOException {
        LocalRepositoryManager lrm = session.getLocalRepositoryManager();
        Artifact timestamped = new DefaultArtifact("org.example", "baz", "jar", "1.0-20240101.120000-1");
        Path path = path(lrm, lrm.getPathForRemoteArtifact(timestamped, CENTRAL, ""));
        write(path);
        lrm.add(session, new LocalArtifactRegistration(timestamped, CENTRAL, Collections.singleton("")));

        Artifact artifact = new DefaultArtifact("org.example", "baz", "jar", "1.0-SNAPSHOT");
        Path copy = path(lrm, lrm.getPathForRemoteArtifact(artifact, CENTRAL, ""));
        assertEquals(path.getParent(), copy.getParent());
        write(copy);
        return copy.toFile();
    }

    private static Path path(LocalRepositoryManager lrm, String path) {
        return lrm.getRepository().getBasedir().toPath().resolve(path);
    }

    private static void write(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[] { 1 });
    }

    private ReactorMavenResolver resolver(DefaultRepositorySystemSession session) {
        return new ReactorMavenResolver(null, session, REPOSITORIES, fallback.resolver());
    }

    private static class FailingFallback {
        private int calls;

        private MavenResolver resolver() {
            return (MavenResolver) Proxy.newProxyInstance(FailingFallback.class.getClassLoader(),
                    new Class<?>[] { MavenResolver.class }, (proxy, method, args) -> {
                        calls++;
                        throw new IOException("Not found in the local repository: " + args[0]);
                    });
        }
    }

}
