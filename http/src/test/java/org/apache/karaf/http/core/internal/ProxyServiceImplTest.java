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
package org.apache.karaf.http.core.internal;

import java.util.Arrays;
import java.util.Dictionary;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.Set;

import org.easymock.Capture;
import org.easymock.CaptureType;
import org.easymock.EasyMock;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

import static org.easymock.EasyMock.anyObject;
import static org.easymock.EasyMock.capture;
import static org.easymock.EasyMock.createNiceMock;
import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.expectLastCall;
import static org.easymock.EasyMock.replay;
import static org.junit.Assert.assertEquals;

public class ProxyServiceImplTest {

    private final Capture<Dictionary<String, Object>> saved = EasyMock.newCapture(CaptureType.LAST);
    private ProxyServiceImpl service;

    @Before
    public void setUp() throws Exception {
        Configuration configuration = createNiceMock(Configuration.class);
        expect(configuration.getProperties()).andAnswer(() -> proxies("/a $[env:TARGET] null", "/b http://b random")).anyTimes();
        expect(configuration.getProcessedProperties(anyObject()))
                .andAnswer(() -> proxies("/a http://resolved null", "/b http://b random")).anyTimes();
        configuration.update(capture(saved));
        expectLastCall().anyTimes();
        ConfigurationAdmin admin = createNiceMock(ConfigurationAdmin.class);
        expect(admin.getConfiguration(ProxyServiceImpl.CONFIGURATION_PID, null)).andReturn(configuration).anyTimes();
        expect(admin.getConfiguration(ProxyServiceImpl.CONFIGURATION_PID)).andReturn(configuration).anyTimes();
        BundleContext context = createNiceMock(BundleContext.class);
        replay(configuration, admin, context);
        service = new ProxyServiceImpl(admin, context);
    }

    private static Dictionary<String, Object> proxies(String... lines) {
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put(ProxyServiceImpl.CONFIGURATION_KEY, lines);
        return properties;
    }

    private Set<String> savedLines() {
        return new HashSet<>(Arrays.asList((String[]) saved.getValue().get(ProxyServiceImpl.CONFIGURATION_KEY)));
    }

    @Test
    public void storedLinesAreKept() throws Exception {
        service.addProxy("/c", "http://c", null);
        assertEquals(Set.of("/a $[env:TARGET] null", "/b http://b random", "/c http://c null"), savedLines());
        service.removeProxy("/c");
        service.removeProxy("/b");
        assertEquals(Set.of("/a $[env:TARGET] null"), savedLines());
    }

    @Test
    public void changedProxyIsSaved() throws Exception {
        service.addProxy("/a", "http://other", null);
        assertEquals(Set.of("/a http://other null", "/b http://b random"), savedLines());
    }

}
