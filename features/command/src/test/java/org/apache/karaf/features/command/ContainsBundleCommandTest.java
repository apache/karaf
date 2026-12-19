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
package org.apache.karaf.features.command;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Arrays;
import java.util.Hashtable;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.karaf.features.Feature;
import org.apache.karaf.features.FeatureState;
import org.apache.karaf.features.FeaturesService;
import org.easymock.EasyMock;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

import static org.junit.Assert.assertEquals;

public class ContainsBundleCommandTest {

    private static final String IO_2_1 = "mvn:commons-io/commons-io/2.1";
    private static final String IO_2_11 = "mvn:commons-io/commons-io/2.11.0";
    private static final String CODEC = "mvn:commons-codec/commons-codec/1.15";

    private final Feature[] features = {
            feature("io-new", "1.0.0", IO_2_11),
            feature("io-old", "2.0.0", IO_2_1),
            feature("io-old", "1.0.0", IO_2_1),
            feature("codec", "1.0.0", CODEC)
    };

    private final Bundle io = bundle("org.apache.commons.io", IO_2_1);
    private final Bundle codec = bundle("org.apache.commons.commons-codec", CODEC + "#root/apps");

    @Test
    public void testBundleId() throws Exception {
        ContainsBundleCommand command = new ContainsBundleCommand();
        command.bundleId = 53L;
        assertEquals(Arrays.asList("io-old/1.0.0", "io-old/2.0.0"), execute(command));
    }

    @Test
    public void testBundleIdInChildRegion() throws Exception {
        ContainsBundleCommand command = new ContainsBundleCommand();
        command.bundleId = 54L;
        assertEquals(Arrays.asList("codec/1.0.0"), execute(command));
    }

    @Test
    public void testSymbolicNameInChildRegion() throws Exception {
        ContainsBundleCommand command = new ContainsBundleCommand();
        command.bundleName = "org.apache.commons.commons-codec";
        assertEquals(Arrays.asList("codec/1.0.0"), execute(command));
    }

    @Test
    public void testPartialSymbolicNameDoesNotMatchOtherVersions() throws Exception {
        ContainsBundleCommand command = new ContainsBundleCommand();
        command.bundleName = "commons.io";
        command.partialMatch = true;
        assertEquals(Arrays.asList("io-old/1.0.0", "io-old/2.0.0"), execute(command));
    }

    @Test
    public void testPartialUrl() throws Exception {
        ContainsBundleCommand command = new ContainsBundleCommand();
        command.bundleUrl = "commons-io/2.1";
        command.partialMatch = true;
        assertEquals(Arrays.asList("io-new/1.0.0", "io-old/1.0.0", "io-old/2.0.0"), execute(command));
    }

    /**
     * Runs the command with a context in the root region, which only sees the commons-io bundle,
     * and returns the name/version of the listed features.
     */
    private List<String> execute(ContainsBundleCommand command) throws Exception {
        BundleContext systemContext = EasyMock.niceMock(BundleContext.class);
        EasyMock.expect(systemContext.getBundle(53L)).andReturn(io).anyTimes();
        EasyMock.expect(systemContext.getBundle(54L)).andReturn(codec).anyTimes();
        EasyMock.expect(systemContext.getBundles()).andReturn(new Bundle[] { io, codec }).anyTimes();
        Bundle systemBundle = EasyMock.niceMock(Bundle.class);
        EasyMock.expect(systemBundle.getBundleContext()).andReturn(systemContext).anyTimes();
        BundleContext rootContext = EasyMock.niceMock(BundleContext.class);
        EasyMock.expect(rootContext.getBundle(0L)).andReturn(systemBundle).anyTimes();
        EasyMock.expect(rootContext.getBundle(53L)).andReturn(io).anyTimes();
        EasyMock.expect(rootContext.getBundles()).andReturn(new Bundle[] { io }).anyTimes();
        FeaturesService service = EasyMock.niceMock(FeaturesService.class);
        EasyMock.expect(service.listFeatures()).andReturn(features).anyTimes();
        EasyMock.expect(service.getState(EasyMock.anyString())).andReturn(FeatureState.Started).anyTimes();
        EasyMock.replay(systemContext, systemBundle, rootContext, service);

        command.setFeaturesService(service);
        command.bundleContext = rootContext;
        command.noFormat = true;

        PrintStream previous = System.out;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        System.setOut(new PrintStream(baos, true));
        try {
            command.execute();
        } finally {
            System.setOut(previous);
        }
        return baos.toString().lines()
                .map(line -> line.split("\\s+"))
                .map(cells -> cells[0] + "/" + cells[1])
                .collect(Collectors.toList());
    }

    private static Feature feature(String name, String version, String location) {
        org.apache.karaf.features.internal.model.Feature feature = new org.apache.karaf.features.internal.model.Feature(name, version);
        feature.getBundle().add(new org.apache.karaf.features.internal.model.Bundle(location));
        return feature;
    }

    private static Bundle bundle(String symbolicName, String location) {
        Bundle bundle = EasyMock.niceMock(Bundle.class);
        EasyMock.expect(bundle.getSymbolicName()).andReturn(symbolicName).anyTimes();
        EasyMock.expect(bundle.getLocation()).andReturn(location).anyTimes();
        EasyMock.expect(bundle.getHeaders()).andReturn(new Hashtable<>()).anyTimes();
        EasyMock.replay(bundle);
        return bundle;
    }

}
