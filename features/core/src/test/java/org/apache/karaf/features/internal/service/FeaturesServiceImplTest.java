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
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.net.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.felix.resolver.ResolverImpl;
import org.apache.karaf.features.Feature;
import org.apache.karaf.features.FeatureEvent;
import org.apache.karaf.features.FeatureState;
import org.apache.karaf.features.FeaturesListener;
import org.apache.karaf.features.FeaturesService;
import org.apache.karaf.features.TestBase;
import org.apache.karaf.features.FeaturesService.Option;
import org.apache.karaf.features.Repository;
import org.apache.karaf.features.RepositoryEvent;
import org.apache.karaf.features.internal.download.DownloadManager;
import org.apache.karaf.features.internal.resolver.Slf4jResolverLog;
import org.apache.karaf.features.internal.service.BundleInstallSupport.FrameworkInfo;
import org.apache.karaf.features.internal.support.TestDownloadManager;
import org.apache.karaf.util.json.JsonReader;
import org.easymock.Capture;
import org.easymock.EasyMock;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.osgi.framework.Bundle;
import org.osgi.framework.Version;
import org.osgi.framework.startlevel.BundleStartLevel;
import org.osgi.framework.wiring.BundleRevision;
import org.osgi.service.resolver.Resolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.expectLastCall;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Test cases for {@link org.apache.karaf.features.internal.service.FeaturesServiceImpl}
 */
public class FeaturesServiceImplTest extends TestBase {

    Logger logger = LoggerFactory.getLogger(FeaturesServiceImplTest.class);
    Resolver resolver = new ResolverImpl(new Slf4jResolverLog(logger));
    File dataFile;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Before
    public void setUp() throws IOException {
        dataFile = File.createTempFile("features", null, null);
        URL.setURLStreamHandlerFactory(protocol -> protocol.equals("custom") ? new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) throws IOException {
                return getClass().getResource(u.getPath()).openConnection();
            }
        } : null);
    }
    
    @After
    public void after() throws Exception {
        Field field = URL.class.getDeclaredField("factory");
        field.setAccessible(true);
        field.set(null, null);
    }
    
    @Test
    public void testListFeatureWithoutVersion() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesServiceImpl impl = featuresServiceWithFeatures(transactionFeature);
        assertNotNull(impl.getFeatures("transaction", null));
        assertSame(transactionFeature, impl.getFeatures("transaction", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0]);
    }

    @Test
    public void testGetFeature() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesServiceImpl impl = featuresServiceWithFeatures(transactionFeature);
        assertNotNull(impl.getFeatures("transaction", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION));
        assertSame(transactionFeature, impl.getFeatures("transaction", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0]);
    }
    
    @Test
    public void testGetFeatureStripVersion() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesServiceImpl impl = featuresServiceWithFeatures(transactionFeature);
        Feature[] features = impl.getFeatures("transaction", "  1.0.0  ");
        assertEquals(1, features.length);
        Feature feature = features[0];
        assertNotNull(feature);
        assertSame("transaction", feature.getName());
    }
    
    @Test
    public void testGetFeatureNotAvailable() throws Exception {
        Feature transactionFeature = feature("transaction", "1.0.0");
        FeaturesServiceImpl impl = featuresServiceWithFeatures(transactionFeature);
        assertEquals(0, impl.getFeatures("activemq", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION).length);
    }
    
    @Test
    public void testGetFeatureHighestAvailable() throws Exception {
        FeaturesServiceImpl impl = featuresServiceWithFeatures(feature("transaction", "1.0.0"),
                                                               feature("transaction", "2.0.0"));
        assertNotNull(impl.getFeatures("transaction", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION));
        assertEquals("2.0.0", impl.getFeatures("transaction", org.apache.karaf.features.internal.model.Feature.DEFAULT_VERSION)[0].getVersion());
    }

    @Test
    public void testCyclicFeatures() throws Exception {
        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        EasyMock.replay(installSupport);
        final FeaturesServiceImpl impl = new FeaturesServiceImpl(new Storage(), null, null, this.resolver, installSupport, null, cfg);
        impl.addRepository(URI.create("custom:cycle/a-references-b.xml"));
        impl.getFeatureCache();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testPersistResolveRequest() throws Exception {
        File resolveFile = new File(folder.getRoot(), "resolve");
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        expect(installSupport.getDataFile("resolve")).andReturn(resolveFile).anyTimes();
        EasyMock.replay(installSupport);
        FeaturesServiceImpl impl = new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                installSupport, null, new FeaturesServiceConfig());

        Deployer.DeploymentRequest request = new Deployer.DeploymentRequest();
        request.requirements = Collections.singletonMap("root", Collections.singleton("feature:example"));
        request.options = EnumSet.of(Option.NoAutoRefreshBundles);
        impl.persistResolveRequest(request);

        Map<String, Object> saved;
        try (InputStream is = new FileInputStream(resolveFile)) {
            saved = (Map<String, Object>) JsonReader.read(is);
        }
        assertEquals(Collections.singletonMap("root", Collections.singletonList("feature:example")), saved.get("features"));
        assertEquals(Collections.singletonList("NoAutoRefreshBundles"), saved.get("options"));
        assertArrayEquals(new String[] { "resolve" }, folder.getRoot().list());
    }
    
    @Test
    public void testRemoveRepo1() throws Exception {
        final FeaturesService featureService = createTestFeatureService();
        URI repoA = URI.create("custom:remove/a.xml");
        featureService.addRepository(repoA);
        Feature a1Feature = featureService.getFeature("a1");
        installFeature(featureService, a1Feature);
        Feature b1Feature = featureService.getFeature("b1");
        installFeature(featureService, b1Feature);
        featureService.removeRepository(repoA);
        assertNotInstalled(featureService, a1Feature);
        assertNotInstalled(featureService, b1Feature);
    }
    
    @Test
    public void testRefreshFeaturesEvents() throws Exception {
        URI repoB = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f2' version='1.0'><bundle>file:bundle2</bundle></feature>"
                + "</features>");
        URI repoA = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <repository>%s</repository>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>", repoB);
        FeaturesService featureService = createTestFeatureService();
        featureService.addRepository(repoA);
        assertNotNull(featureService.getFeature("f2"));
        RepositoryEvents events = new RepositoryEvents();
        featureService.registerListener(events);

        featureService.refreshFeatures(EnumSet.noneOf(Option.class));

        Set<URI> refreshed = new HashSet<>();
        for (RepositoryEvent event : events.received) {
            assertEquals(RepositoryEvent.EventType.RepositoryRefreshed, event.getType());
            refreshed.add(event.getRepository().getURI());
        }
        assertEquals(new HashSet<>(Arrays.asList(repoA, repoB)), refreshed);
        assertEquals(2, events.received.size());
    }

    @Test
    public void testRefreshRepositoryEvent() throws Exception {
        URI uri = createTempRepo("<features name='test' xmlns='http://karaf.apache.org/xmlns/features/v1.0.0'>"
                + "  <feature name='f1' version='1.0'><bundle>file:bundle1</bundle></feature>"
                + "</features>");
        FeaturesService svc = createTestFeatureService();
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
        FeaturesService svc = createTestFeatureService();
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
        FeaturesService svc = createTestFeatureService();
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
        FeaturesService svc = createTestFeatureService();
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
    public void testGetFeatureWithVersion() throws Exception {
        final FeaturesService featureService = createTestFeatureService();
        URI repoA = URI.create("custom:f09.xml");
        featureService.addRepository(repoA);
        Feature feature = featureService.getFeature("test", "1.0.0");
        assertEquals("1.0.0", feature.getVersion());
    }

    @Test
    public void testInstallAndUpdate() throws Exception {
        final FeaturesService featureService = createTestFeatureService();
        URI repoA = URI.create("custom:f09.xml");
        featureService.addRepository(repoA);
        Feature test100 = featureService.getFeature("test", "1.0.0");
        installFeature(featureService, test100);
        assertInstalled(featureService, test100);
        Feature test110 = featureService.getFeature("test", "1.1.0");
        featureService.installFeature(test110, EnumSet.of(Option.Upgrade));
        waitInstalled(featureService, test110);
        assertNotInstalled(featureService, test100);
    }

    @Test
    public void testInstallAndStop() throws Exception {
        Capture<Bundle> stoppedBundle = Capture.newInstance();

        Bundle bundle = EasyMock.niceMock(Bundle.class);
        BundleStartLevel bundleStartLevel = EasyMock.niceMock(BundleStartLevel.class);
        BundleRevision bundleRevision = EasyMock.niceMock(BundleRevision.class);

        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        FrameworkInfo dummyInfo = new FrameworkInfo();
        expect(installSupport.getInfo()).andReturn(dummyInfo).atLeastOnce();
        expect(installSupport.installBundle(EasyMock.eq("root"), EasyMock.eq("a100"), anyObject())).andReturn(bundle);
        installSupport.startBundle(bundle);
        expectLastCall();
        expect(bundle.getBundleId()).andReturn(1L).anyTimes();
        expect(bundle.getSymbolicName()).andReturn("a").anyTimes();
        expect(bundle.getVersion()).andReturn(new Version("1.0.0")).anyTimes();
        expect(bundle.getHeaders()).andReturn(new Hashtable<>()).anyTimes();
        expect(bundle.adapt(BundleStartLevel.class)).andReturn(bundleStartLevel).anyTimes();
        expect(bundle.adapt(BundleRevision.class)).andReturn(bundleRevision).anyTimes();
        expect(bundleRevision.getBundle()).andReturn(bundle).anyTimes();
        expect(bundleRevision.getCapabilities(null)).andReturn(Collections.emptyList()).anyTimes();
        expect(bundleRevision.getRequirements(null)).andReturn(Collections.emptyList()).anyTimes();
        EasyMock.replay(installSupport, bundle, bundleStartLevel, bundleRevision);
        FeaturesService featureService =  new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                installSupport, null, cfg) {
            @Override
            protected DownloadManager createDownloadManager() throws IOException {
                return new TestDownloadManager(FeaturesServiceImplTest.class, "data1");
            }
        };

        URI repoA = URI.create("custom:data1/features.xml");
        featureService.addRepository(repoA);
        Feature test100 = featureService.getFeature("f", "1.0.0");
        installFeature(featureService, test100);
        assertInstalled(featureService, test100);

        dummyInfo.bundles.put(1L, bundle);
        Map<String, Map<String, FeatureState>> states = new HashMap<>();
        states.computeIfAbsent("root", k -> new HashMap<>()).put("f/1.0.0", FeatureState.Resolved);
        EasyMock.reset(installSupport, bundle, bundleRevision, bundleStartLevel);
        expect(installSupport.getInfo()).andReturn(dummyInfo).anyTimes();
        installSupport.stopBundle(EasyMock.capture(stoppedBundle), EasyMock.anyInt());
        expectLastCall();
        expect(bundle.getBundleId()).andReturn(1L).anyTimes();
        expect(bundle.getSymbolicName()).andReturn("a").anyTimes();
        expect(bundle.getVersion()).andReturn(new Version("1.0.0")).anyTimes();
        expect(bundle.getHeaders()).andReturn(new Hashtable<>()).anyTimes();
        expect(bundle.adapt(BundleStartLevel.class)).andReturn(bundleStartLevel).anyTimes();
        expect(bundle.adapt(BundleRevision.class)).andReturn(bundleRevision).anyTimes();
        expect(bundleRevision.getBundle()).andReturn(bundle).anyTimes();
        expect(bundleRevision.getCapabilities(null)).andReturn(Collections.emptyList()).anyTimes();
        expect(bundleRevision.getRequirements(null)).andReturn(Collections.emptyList()).anyTimes();
        EasyMock.replay(installSupport, bundle, bundleRevision, bundleStartLevel);

        featureService.updateFeaturesState(states, EnumSet.noneOf(Option.class));
        assertSame(bundle, stoppedBundle.getValue());
    }

    /**
     * A feature version with a leading zero in a numeric segment (1.0.01) must be reported as installed and started,
     * and its state must be changeable using its own id (KARAF-5784, KARAF-7163).
     */
    @Test
    public void testInstallAndStopFeatureWithLeadingZeroInVersion() throws Exception {
        Capture<Bundle> stoppedBundle = Capture.newInstance();

        Bundle bundle = EasyMock.niceMock(Bundle.class);
        BundleStartLevel bundleStartLevel = EasyMock.niceMock(BundleStartLevel.class);
        BundleRevision bundleRevision = EasyMock.niceMock(BundleRevision.class);

        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        FrameworkInfo dummyInfo = new FrameworkInfo();
        expect(installSupport.getInfo()).andReturn(dummyInfo).atLeastOnce();
        expect(installSupport.installBundle(EasyMock.eq("root"), EasyMock.eq("a100"), anyObject())).andReturn(bundle);
        installSupport.startBundle(bundle);
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleStartLevel, bundleRevision);
        FeaturesService featureService =  new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                installSupport, null, cfg) {
            @Override
            protected DownloadManager createDownloadManager() throws IOException {
                return new TestDownloadManager(FeaturesServiceImplTest.class, "data1");
            }
        };

        featureService.addRepository(URI.create("custom:leadingzero/features.xml"));
        Feature feature = featureService.getFeature("f", "1.0.01");
        assertEquals("1.0.01", feature.getVersion());
        installFeature(featureService, feature);
        assertInstalled(featureService, feature);
        assertEquals(FeatureState.Started, featureService.getState(feature.getId()));
        assertEquals(1, featureService.listInstalledFeatures().length);

        dummyInfo.bundles.put(1L, bundle);
        Map<String, Map<String, FeatureState>> states = new HashMap<>();
        states.computeIfAbsent("root", k -> new HashMap<>()).put(feature.getId(), FeatureState.Resolved);
        EasyMock.reset(installSupport, bundle, bundleRevision, bundleStartLevel);
        expect(installSupport.getInfo()).andReturn(dummyInfo).anyTimes();
        installSupport.stopBundle(EasyMock.capture(stoppedBundle), EasyMock.anyInt());
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleRevision, bundleStartLevel);

        featureService.updateFeaturesState(states, EnumSet.noneOf(Option.class));
        assertSame(bundle, stoppedBundle.getValue());
        assertEquals(FeatureState.Resolved, featureService.getState(feature.getId()));
    }

    /**
     * A feature whose version is not a valid OSGi version, even after cleaning, must not break listing, stopping and
     * uninstalling a feature installed before its repository was added, nor querying its own state.
     */
    @Test
    public void testFeatureWithInvalidVersionDoesNotBreakOtherFeatures() throws Exception {
        Capture<Bundle> stoppedBundle = Capture.newInstance();

        Bundle bundle = EasyMock.niceMock(Bundle.class);
        BundleStartLevel bundleStartLevel = EasyMock.niceMock(BundleStartLevel.class);
        BundleRevision bundleRevision = EasyMock.niceMock(BundleRevision.class);

        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        FrameworkInfo dummyInfo = new FrameworkInfo();
        expect(installSupport.getInfo()).andReturn(dummyInfo).atLeastOnce();
        expect(installSupport.installBundle(EasyMock.eq("root"), EasyMock.eq("a100"), anyObject())).andReturn(bundle);
        installSupport.startBundle(bundle);
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleStartLevel, bundleRevision);
        FeaturesService featureService = new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                installSupport, null, cfg) {
            @Override
            protected DownloadManager createDownloadManager() throws IOException {
                return new TestDownloadManager(FeaturesServiceImplTest.class, "data1");
            }
        };

        featureService.addRepository(URI.create("custom:invalidversion/f.xml"));
        Feature feature = featureService.getFeature("f", "1.0.0");
        installFeature(featureService, feature);
        assertInstalled(featureService, feature);

        // the repository with the invalid version is added after f was installed
        featureService.addRepository(URI.create("custom:invalidversion/bad.xml"));
        assertEquals(1, featureService.listInstalledFeatures().length);
        assertEquals(1, featureService.listRequiredFeatures().length);
        assertEquals(FeatureState.Uninstalled, featureService.getState("bad/1.0.0.beta+1"));
        Feature bad = featureService.getFeature("bad", "1.0.0.beta+1");
        assertNotNull(bad);
        assertNull(featureService.getFeature("bad", "1.0.0.missing+1"));
        assertNull(featureService.getFeature("bad"));
        assertFalse(featureService.isInstalled(bad));
        assertFalse(featureService.isRequired(bad));

        // stop
        dummyInfo.bundles.put(1L, bundle);
        Map<String, Map<String, FeatureState>> states = new HashMap<>();
        states.computeIfAbsent("root", k -> new HashMap<>()).put(feature.getId(), FeatureState.Resolved);
        EasyMock.reset(installSupport, bundle, bundleRevision, bundleStartLevel);
        expect(installSupport.getInfo()).andReturn(dummyInfo).anyTimes();
        installSupport.stopBundle(EasyMock.capture(stoppedBundle), EasyMock.anyInt());
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleRevision, bundleStartLevel);
        featureService.updateFeaturesState(states, EnumSet.noneOf(Option.class));
        assertSame(bundle, stoppedBundle.getValue());
        assertEquals(FeatureState.Resolved, featureService.getState(feature.getId()));

        // uninstall
        EasyMock.reset(installSupport, bundle, bundleRevision, bundleStartLevel);
        expect(installSupport.getInfo()).andReturn(dummyInfo).anyTimes();
        installSupport.uninstall(bundle);
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleRevision, bundleStartLevel);
        featureService.uninstallFeature("f", "1.0.0", EnumSet.noneOf(Option.class));
        assertNotInstalled(featureService, feature);
        EasyMock.verify(installSupport);
    }

    /**
     * A feature with the same name as a valid feature but an unparseable OSGi version must not break
     * looking up or installing the valid feature.
     */
    @Test
    public void testFeatureWithSameNameAndInvalidVersionDoesNotBreakInstall() throws Exception {
        Bundle bundle = EasyMock.niceMock(Bundle.class);
        BundleStartLevel bundleStartLevel = EasyMock.niceMock(BundleStartLevel.class);
        BundleRevision bundleRevision = EasyMock.niceMock(BundleRevision.class);

        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        FrameworkInfo dummyInfo = new FrameworkInfo();
        expect(installSupport.getInfo()).andReturn(dummyInfo).atLeastOnce();
        expect(installSupport.installBundle(EasyMock.eq("root"), EasyMock.eq("a100"), anyObject())).andReturn(bundle);
        installSupport.startBundle(bundle);
        expectLastCall();
        expectBundleA(bundle, bundleStartLevel, bundleRevision);
        EasyMock.replay(installSupport, bundle, bundleStartLevel, bundleRevision);
        FeaturesService featureService = new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                installSupport, null, cfg) {
            @Override
            protected DownloadManager createDownloadManager() throws IOException {
                return new TestDownloadManager(FeaturesServiceImplTest.class, "data1");
            }
        };

        featureService.addRepository(URI.create("custom:invalidversion/same-name.xml"));
        Feature valid = featureService.getFeature("f", "1.0.0");
        assertNotNull(valid);
        assertEquals("1.0.0", valid.getVersion());
        assertSame(valid, featureService.getFeature("f"));
        Feature invalid = featureService.getFeature("f", "1.0.0.beta+1");
        assertNotNull(invalid);
        assertEquals("1.0.0.beta+1", invalid.getVersion());

        featureService.installFeature("f");
        waitInstalled(featureService, valid);
        assertInstalled(featureService, valid);
        assertFalse(featureService.isInstalled(invalid));
        assertEquals(1, featureService.listInstalledFeatures().length);
        assertEquals(1, featureService.listRequiredFeatures().length);
        EasyMock.verify(installSupport);
    }

    private static void expectBundleA(Bundle bundle, BundleStartLevel bundleStartLevel,
                                      BundleRevision bundleRevision) {
        expect(bundle.getBundleId()).andReturn(1L).anyTimes();
        expect(bundle.getSymbolicName()).andReturn("a").anyTimes();
        expect(bundle.getVersion()).andReturn(new Version("1.0.0")).anyTimes();
        expect(bundle.getHeaders()).andReturn(new Hashtable<>()).anyTimes();
        expect(bundle.adapt(BundleStartLevel.class)).andReturn(bundleStartLevel).anyTimes();
        expect(bundle.adapt(BundleRevision.class)).andReturn(bundleRevision).anyTimes();
        expect(bundleRevision.getBundle()).andReturn(bundle).anyTimes();
        expect(bundleRevision.getCapabilities(null)).andReturn(Collections.emptyList()).anyTimes();
        expect(bundleRevision.getRequirements(null)).andReturn(Collections.emptyList()).anyTimes();
    }

    @Test
    public void testRemoveRepo2() throws Exception {
        final FeaturesService featureService = createTestFeatureService();
        URI repoA = URI.create("custom:remove/a.xml");
        URI repoB = URI.create("custom:remove/b.xml");
        featureService.addRepository(repoA);
        featureService.addRepository(repoB);
        Feature a1Feature = featureService.getFeature("a1");
        installFeature(featureService, a1Feature);
        Feature b1Feature = featureService.getFeature("b1");
        installFeature(featureService, b1Feature);
        featureService.removeRepository(repoA);
        assertNotInstalled(featureService, a1Feature);
        assertInstalled(featureService, b1Feature);
    }

    private FeaturesServiceImpl featuresServiceWithFeatures(Feature... staticFeatures) {
        final Map<String, Map<String, Feature>> features = features(staticFeatures);
        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        EasyMock.replay(installSupport);
        final FeaturesServiceImpl impl = new FeaturesServiceImpl(new Storage(), null, null, this.resolver, installSupport, null, cfg ) {
            protected Map<String,Map<String,Feature>> getFeatureCache() throws Exception {
                return features;
            }
        };
        return impl;
    }

    private URI createTempRepo(String repoContent, Object... variables) throws IOException {
        File tmp = File.createTempFile("karaf", ".feature");
        PrintWriter pw = new PrintWriter(new FileWriter(tmp));
        pw.printf(repoContent, variables);
        pw.close();
        return tmp.toURI();
    }

    private void writeRepo(URI uri, String repoContent) throws IOException {
        PrintWriter pw = new PrintWriter(new FileWriter(new File(uri)));
        pw.print(repoContent);
        pw.close();
    }

    private FeaturesServiceImpl createTestFeatureService() {
        FeaturesServiceConfig cfg = new FeaturesServiceConfig();
        BundleInstallSupport installSupport = EasyMock.niceMock(BundleInstallSupport.class);
        FrameworkInfo dummyInfo = new FrameworkInfo();
        expect(installSupport.getInfo()).andReturn(dummyInfo).atLeastOnce();
        EasyMock.replay(installSupport);
        return new FeaturesServiceImpl(new Storage(), null, null, this.resolver,
                                       installSupport, null, cfg);
    }

    private void assertNotInstalled(FeaturesService featureService, Feature feature) {
        assertFalse("Feature " + feature.getName() + " should not be installed anymore after removal of repo",
                    featureService.isInstalled(feature));
    }
    
    private void assertInstalled(FeaturesService featureService, Feature feature) {
        assertTrue("Feature " + feature.getName() + " should still be installed after removal of repo",
                    featureService.isInstalled(feature));
    }

    private void installFeature(final FeaturesService featureService, Feature feature)
        throws Exception {
        featureService.installFeature(feature, EnumSet.noneOf(Option.class));
        waitInstalled(featureService, feature);
    }

    private void waitInstalled(final FeaturesService featureService, Feature feature)
        throws InterruptedException {
        int count = 40;
        while (!featureService.isInstalled(feature) && count > 0) {
            Thread.sleep(100);
            count --;
        }
        if (count == 0) {
            throw new RuntimeException("Feature " + feature + " not installed.");
        }
    }
    
    /**
     * This test ensures that every feature get installed only once, even if it appears multiple times in the list
     * of transitive feature dependencies (KARAF-1600)
     */
    /*
    @Test
    @SuppressWarnings("unchecked")
    public void testNoDuplicateFeaturesInstallation() throws Exception {
        final List<Feature> installed = new LinkedList<Feature>();
        BundleManager bundleManager = EasyMock.createMock(BundleManager.class);
        expect(bundleManager.installBundleIfNeeded(EasyMock.anyObject(String.class), EasyMock.anyInt(), EasyMock.anyObject(String.class)))
            .andReturn(new BundleInstallerResult(createDummyBundle(1l, "", headers()), true)).anyTimes();
        bundleManager.refreshBundles(EasyMock.anyObject(Set.class), EasyMock.anyObject(Set.class), EasyMock.anyObject(EnumSet.class));
        EasyMock.expectLastCall();
        final FeaturesServiceImpl impl = new FeaturesServiceImpl(bundleManager, null) {
            // override methods which refers to bundle context to avoid mocking everything
            @Override
            protected boolean loadState() {
                return true;
            }

            @Override
            protected void saveDigraph() {

            }

            @Override
            protected void doInstallFeature(InstallationState state, Feature feature, boolean verbose) throws Exception {
                installed.add(feature);

                super.doInstallFeature(state, feature, verbose);
            }

        };
        replay(bundleManager);
        impl.addRepository(getClass().getResource("repo2.xml").toURI());
        impl.installFeature("all");

        // copying the features to a set to filter out the duplicates
        Set<Feature> noduplicates = new HashSet<Feature>();
        noduplicates.addAll(installed);

        assertEquals("Every feature should only have been installed once", installed.size(), noduplicates.size());
    }

    @Test
    public void testGetOptionalImportsOnly() {
        BundleManager bundleManager = new BundleManager(null, 0l);

        List<Clause> result = bundleManager.getOptionalImports("org.apache.karaf,org.apache.karaf.optional;resolution:=optional");
        assertEquals("One optional import expected", 1, result.size());
        assertEquals("org.apache.karaf.optional", result.get(0).getName());

        result = bundleManager.getOptionalImports(null);
        assertNotNull(result);
        assertEquals("No optional imports expected", 0, result.size());
    }
    */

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
