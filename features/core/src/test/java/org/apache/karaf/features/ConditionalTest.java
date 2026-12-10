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
package org.apache.karaf.features;

import static org.hamcrest.Matchers.contains;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThat;
import static org.junit.Assert.assertTrue;

import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.karaf.features.internal.service.RepositoryImpl;
import org.junit.Test;


public class ConditionalTest {

    @Test
    public void testLoad() throws Exception {
        verify(new RepositoryImpl(getClass().getResource("internal/service/f06.xml").toURI()));
    }

    @Test
    public void testLoadJson() throws Exception {
        verify(new RepositoryImpl(getClass().getResource("internal/service/f06.json").toURI()));
    }

    @Test
    public void testLoadThroughOpener() throws Exception {
        verifyOpened(getClass().getResource("internal/service/f06.xml").toURI(), "f06.xml");
    }

    @Test
    public void testLoadJsonThroughOpener() throws Exception {
        verifyOpened(getClass().getResource("internal/service/f06.json").toURI(), "f06.json");
    }

    // No mvn URL handler is registered here, as without Pax URL: only the opener can read these.

    @Test
    public void testLoadMavenThroughOpener() throws Exception {
        verifyOpened(URI.create("mvn:org.apache.karaf.test/f06/1.0/xml/features"), "f06.xml");
    }

    @Test
    public void testLoadMavenJsonThroughOpener() throws Exception {
        verifyOpened(URI.create("mvn:org.apache.karaf.test/f06/1.0/json/features"), "f06.json");
    }

    private static void verifyOpened(URI uri, String resource) {
        AtomicBoolean opened = new AtomicBoolean();
        RepositoryImpl r = new RepositoryImpl(uri, false, u -> {
            opened.set(true);
            return ConditionalTest.class.getResourceAsStream("internal/service/" + resource);
        });
        assertTrue("repository not read through the opener", opened.get());
        verify(r);
        assertEquals(uri.toASCIIString(), r.getFeatures()[0].getRepositoryUrl());
    }

    private static void verify(RepositoryImpl r) {
        Feature[] features = r.getFeatures();
        assertEquals(1, features.length);
        Feature feature = features[0];

        assertEquals(2,feature.getConditional().size());

        Conditional conditional1 = feature.getConditional().get(0);
        assertThat(conditional1.getCondition(), contains("http"));
        assertEquals(1, conditional1.getBundles().size());
        assertEquals("spring-condition-http", conditional1.asFeature().getName());

        Conditional conditional2 = feature.getConditional().get(1);
        assertThat(conditional2.getCondition(), contains("req:osgi.ee;filter:=\"(&(osgi.ee=JavaSE)(!(version>=1.7)))\""));
    }
    
}
