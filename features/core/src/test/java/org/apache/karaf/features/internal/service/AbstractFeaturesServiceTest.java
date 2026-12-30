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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.karaf.features.BundleInfo;
import org.apache.karaf.features.DeploymentEvent;
import org.apache.karaf.features.DeploymentListener;
import org.apache.karaf.features.Feature;
import org.apache.karaf.features.FeatureEvent;
import org.apache.karaf.features.FeaturesListener;
import org.apache.karaf.features.FeaturesService;
import org.apache.karaf.features.Repository;
import org.apache.karaf.features.RepositoryEvent;
import org.apache.karaf.features.TestBase;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Abstract test class with tests that work against the {@link FeaturesService} API,
 * shared between {@link FeaturesServiceImpl} and {@link SimpleFeaturesServiceImpl}.
 */
public abstract class AbstractFeaturesServiceTest extends TestBase {

    /**
     * Create a FeaturesService pre-populated with the given features in its cache.
     */
    protected abstract FeaturesService createServiceWithFeatures(Feature... features) throws Exception;

    /**
     * Create a FeaturesService that can load repositories from URIs.
     */
    protected FeaturesService createServiceForRepoTests() throws Exception {
        return createServiceForRepoTests(new Storage());
    }

    /**
     * Create a FeaturesService that can load repositories from URIs and keeps its state in the given storage.
     */
    protected abstract FeaturesService createServiceForRepoTests(StateStorage storage) throws Exception;

    protected URI createTempRepo(String repoContent, Object... variables) throws IOException {
        File tmp = File.createTempFile("karaf", ".feature");
        PrintWriter pw = new PrintWriter(new FileWriter(tmp));
        pw.printf(repoContent, variables);
        pw.close();
        return tmp.toURI();
    }

    protected void writeRepo(URI uri, String repoContent) throws IOException {
        PrintWriter pw = new PrintWriter(new FileWriter(new File(uri)));
        pw.print(repoContent);
        pw.close();
    }

    //
    // Feature query tests
    //

    @Test
    public void testListFeatureWithoutVersion() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesService svc = createServiceWithFeatures(transactionFeature);
        assertNotNull(svc.getFeatures("transaction", null));
        assertSame(transactionFeature, svc.getFeatures("transaction",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0]);
    }

    @Test
    public void testGetFeature() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesService svc = createServiceWithFeatures(transactionFeature);
        assertNotNull(svc.getFeatures("transaction",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION));
        assertSame(transactionFeature, svc.getFeatures("transaction",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0]);
    }

    @Test
    public void testGetFeatureStripVersion() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesService svc = createServiceWithFeatures(transactionFeature);
        Feature[] features = svc.getFeatures("transaction", "  1.0.0  ");
        assertEquals(1, features.length);
        Feature feature = features[0];
        assertNotNull(feature);
        assertSame("transaction", feature.getName());
    }

    @Test
    public void testGetFeatureNotAvailable() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesService svc = createServiceWithFeatures(transactionFeature);
        assertEquals(0, svc.getFeatures("activemq",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION).length);
    }

    @Test
    public void testGetFeatureHighestAvailable() throws Exception {
        FeaturesService svc = createServiceWithFeatures(
                feature("transaction", "1.0.0"),
                feature("transaction", "2.0.0"));
        assertNotNull(svc.getFeatures("transaction",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION));
        assertEquals("2.0.0", svc.getFeatures("transaction",
                org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0].getVersion());
    }

    //
    // Repository tests
    //

    @Test
    public void testGetFeaturesShouldHandleDifferentVersionPatterns() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='0.1'><feature version='[0.1,0.3)'>f2</feature></feature>"
                + "  <feature name='f2' version='0.1'><bundle>bundle1</bundle></feature>"
                + "  <feature name='f2' version='0.2'><bundle>bundle2</bundle></feature>"
                + "</features>");

        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);

        assertEquals(feature("f2", "0.2"), svc.getFeatures("f2", "[0.1,0.3)")[0]);
        assertEquals(feature("f2", "0.2"), svc.getFeatures("f2", "0.0.0")[0]);
        assertEquals(feature("f2", "0.2"), svc.getFeatures("f2", "0.2")[0]);
        assertEquals(0, svc.getFeatures("f2", "0.3").length);
    }

    @Test
    public void testSchemaValidation() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <featur><bundle>somebundle</bundle></featur></features>");

        FeaturesService svc = createServiceForRepoTests();
        try {
            svc.addRepository(uri);
            org.junit.Assert.fail("exception expected");
        } catch (Exception e) {
            org.junit.Assert.assertTrue(e.getMessage().contains("Unable to validate"));
        }
    }

    @Test
    public void testLoadOldFeatureFile() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1'><bundle>file:bundle1</bundle><bundle>file:bundle2</bundle></feature>"
                + "</features>");

        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        Feature[] features = svc.getFeatures("f1");
        assertEquals(1, features.length);
        Feature feat = features[0];
        assertNotNull("No feature named f1 found", feat);
        java.util.List<BundleInfo> bundles = feat.getBundles();
        assertEquals(2, bundles.size());
    }

    @Test
    public void testJsonFeatureFile() throws Exception {
        URI uri = createTempRepo("{" +
                "\"name\": \"test\"," +
                "\"feature\": [" +
                "{ \"name\": \"f1\", " +
                "\"bundle\": [" +
                "{ \"location\": \"file:bundle1\" }," +
                "{ \"location\": \"file:bundle2\" }" +
                "]" +
                "}" +
                "]" +
                "}");

        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        Feature[] features = svc.getFeatures("f1");
        assertEquals(1, features.length);
        Feature feat = features[0];
        assertNotNull("No feature named f1 found", feat);
        java.util.List<BundleInfo> bundles = feat.getBundles();
        assertEquals(2, bundles.size());
    }

    @Test
    public void testRefreshRepositoryEvent() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);
        writeRepo(uri, "<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "</features>");

        svc.refreshRepository(uri);

        assertEquals(1, events.received.size());
        RepositoryEvent event = events.received.get(0);
        assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, event.getType());
        assertEquals(uri, event.getRepository().getURI());
        assertEquals(2, event.getRepository().getFeatures().length);
        assertNotNull(svc.getFeature("f2"));
    }

    @Test
    public void testRefreshRepositoryNotAddedEvent() throws Exception {
        URI repoA = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");
        URI repoB = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(repoA);
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);

        svc.refreshRepositories(new LinkedHashSet<>(Arrays.asList(repoA, repoB)));

        assertEquals(1, events.received.size());
        assertEquals(repoA, events.received.get(0).getRepository().getURI());
        assertNull(svc.getFeature("f2"));
    }

    @Test
    public void testRefreshRepositoryReferencedEvent() throws Exception {
        URI repoB = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "</features>");
        URI repoA = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <repository>%s</repository>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>", repoB);
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(repoA);
        assertNotNull(svc.getFeature("f2"));
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);
        writeRepo(repoB, "<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "  <feature name='f3' version='1.0'><bundle>file:bundle3</bundle></feature>"
                + "</features>");

        svc.refreshRepository(repoA);

        Map<URI, Repository> refreshed = new HashMap<>();
        for (RepositoryEvent event : events.received) {
            assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, event.getType());
            refreshed.put(event.getRepository().getURI(), event.getRepository());
        }
        assertEquals(new HashSet<>(Arrays.asList(repoA, repoB)), refreshed.keySet());
        assertEquals(2, events.received.size());
        assertEquals(2, refreshed.get(repoB).getFeatures().length);
        assertNotNull(svc.getFeature("f3"));
    }

    @Test
    public void testRefreshRepositoryNewReferenceEvent() throws Exception {
        URI repoA = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");
        URI repoC = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f3' version='1.0'><bundle>file:bundle3</bundle></feature>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(repoA);
        assertNull(svc.getFeature("f3"));
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);
        writeRepo(repoA, "<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <repository>" + repoC + "</repository>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");

        svc.refreshRepository(repoA);

        Set<URI> refreshed = new HashSet<>();
        for (RepositoryEvent event : events.received) {
            assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, event.getType());
            refreshed.add(event.getRepository().getURI());
        }
        assertEquals(new HashSet<>(Arrays.asList(repoA, repoC)), refreshed);
        assertEquals(2, events.received.size());
        assertNotNull(svc.getFeature("f3"));
    }

    @Test
    public void testRefreshRepositoryListenerFailure() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        svc.registerListener(new RepositoryEvents() {
            @Override
            public void repositoryEvent(RepositoryEvent event) {
                if (!event.isReplay()) {
                    throw new IllegalStateException("Unknown repository event type: " + event.getType());
                }
            }
        });
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);

        svc.refreshRepository(uri);

        assertEquals(1, events.received.size());
        assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, events.received.get(0).getType());
        assertEquals(uri, events.received.get(0).getRepository().getURI());
    }

    @Test
    public void testRefreshFeaturesEventsAfterRestart() throws Exception {
        URI repoB = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "</features>");
        URI repoA = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <repository>%s</repository>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>", repoB);
        MemoryStorage storage = new MemoryStorage();
        createServiceForRepoTests(storage).addRepository(repoA);
        // a new service on the saved state, as after a restart: nothing has loaded its repositories yet
        FeaturesService svc = createServiceForRepoTests(storage);
        RepositoryEvents events = new RepositoryEvents();
        svc.registerListener(events);

        svc.refreshFeatures(EnumSet.noneOf(FeaturesService.Option.class));

        Set<URI> refreshed = new HashSet<>();
        for (RepositoryEvent event : events.received) {
            assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, event.getType());
            refreshed.add(event.getRepository().getURI());
        }
        assertEquals(new HashSet<>(Arrays.asList(repoA, repoB)), refreshed);
        assertEquals(2, events.received.size());
    }

    @Test(timeout = 30000)
    public void testRemoveRepositoryWithUninstall() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'/>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        Feature f1 = svc.getFeature("f1");
        svc.installFeature(f1.getName());
        assertTrue(svc.isInstalled(f1));

        svc.removeRepository(uri, true);

        assertFalse(svc.isInstalled(f1));
        assertEquals(0, svc.listRepositories().length);
    }

    //
    // Deployment tests
    //

    @Test
    public void testInstallDuringDeployment() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'/>"
                + "  <feature name='f2' version='1.0'/>"
                + "</features>");
        FeaturesService svc = createServiceForRepoTests();
        svc.addRepository(uri);
        InstallDuringDeployment listener = new InstallDuringDeployment(svc, "f2");
        svc.registerListener(listener);

        svc.installFeature("f1");
        assertTrue(listener.finished.await(30, TimeUnit.SECONDS));

        assertTrue(svc.isInstalled(svc.getFeature("f1")));
        assertTrue(svc.isInstalled(svc.getFeature("f2")));
    }

    //
    // Shared helpers
    //

    /**
     * Installs a feature from the deployment thread, while the first deployment is running.
     */
    static class InstallDuringDeployment implements DeploymentListener {
        final CountDownLatch finished = new CountDownLatch(2);
        private final FeaturesService svc;
        private final String feature;
        private boolean requested;

        InstallDuringDeployment(FeaturesService svc, String feature) {
            this.svc = svc;
            this.feature = feature;
        }

        @Override
        public void deploymentEvent(DeploymentEvent event) {
            if (event == DeploymentEvent.DEPLOYMENT_STARTED && !requested) {
                requested = true;
                // interrupts the wait for the new deployment, which can't run before this one ends
                Thread.currentThread().interrupt();
                try {
                    svc.installFeature(feature);
                } catch (Exception e) {
                    // checked by the installed features
                }
            } else if (event == DeploymentEvent.DEPLOYMENT_FINISHED && requested) {
                finished.countDown();
            }
        }
    }

    static class RepositoryEvents implements FeaturesListener {
        final List<RepositoryEvent> received = new ArrayList<>();

        @Override
        public void featureEvent(FeatureEvent event) {
        }

        @Override
        public void repositoryEvent(RepositoryEvent event) {
            if (!event.isReplay()) {
                received.add(event);
            }
        }
    }

    /**
     * Keeps the saved state in memory, so that another service can load it.
     */
    static class MemoryStorage extends StateStorage {
        private byte[] saved;

        @Override
        protected InputStream getInputStream() {
            return saved != null ? new ByteArrayInputStream(saved) : null;
        }

        @Override
        protected OutputStream getOutputStream() {
            return new ByteArrayOutputStream() {
                @Override
                public void close() {
                    saved = toByteArray();
                }
            };
        }
    }

    static class Storage extends StateStorage {
        @Override
        protected InputStream getInputStream() throws IOException {
            return null;
        }
        @Override
        protected OutputStream getOutputStream() throws IOException {
            return null;
        }
    }

}
