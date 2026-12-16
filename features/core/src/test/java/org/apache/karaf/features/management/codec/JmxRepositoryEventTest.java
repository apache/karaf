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
package org.apache.karaf.features.management.codec;

import static org.apache.karaf.features.management.FeaturesServiceMBean.REPOSITORY_EVENT_EVENT_TYPE;
import static org.apache.karaf.features.management.FeaturesServiceMBean.REPOSITORY_EVENT_EVENT_TYPE_REFRESHED;
import static org.apache.karaf.features.management.FeaturesServiceMBean.REPOSITORY_URI;
import static org.junit.Assert.assertEquals;

import java.net.URI;

import javax.management.openmbean.CompositeData;

import org.apache.karaf.features.Repository;
import org.apache.karaf.features.RepositoryEvent;
import org.apache.karaf.features.internal.model.Features;
import org.apache.karaf.features.internal.service.RepositoryImpl;
import org.junit.Test;

public class JmxRepositoryEventTest {

    @Test
    public void testJmxRepositoryEventCompositeData() throws Exception {
        URI uri = new URI("mvn:org.test/test/1.0.0/xml/features");
        Repository repository = new RepositoryImpl(uri, new Features(), false);
        RepositoryEvent event = new RepositoryEvent(repository, RepositoryEvent.EventType.RepositoryRefreshed, false);

        JmxRepositoryEvent jmxRepositoryEvent = new JmxRepositoryEvent(event);
        CompositeData compositeData = jmxRepositoryEvent.asCompositeData();

        assertEquals(uri.toString(), compositeData.get(REPOSITORY_URI));
        assertEquals(REPOSITORY_EVENT_EVENT_TYPE_REFRESHED, compositeData.get(REPOSITORY_EVENT_EVENT_TYPE));
    }
}
