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
package org.apache.karaf.itests.persistence;

import java.util.Map;
import java.util.Properties;

import javax.sql.DataSource;

import org.apache.karaf.itests.BaseTest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ops4j.pax.exam.junit.PaxExam;
import org.ops4j.pax.exam.spi.reactors.ExamReactorStrategy;
import org.ops4j.pax.exam.spi.reactors.PerMethod;
import org.osgi.service.jdbc.DataSourceFactory;

import static org.junit.Assert.assertEquals;

/**
 * Stores and reads an entity with each persistence engine.
 */
@RunWith(PaxExam.class)
@ExamReactorStrategy(PerMethod.class)
public class PersistenceTest extends BaseTest {

    @Test
    public void eclipselink() throws Exception {
        storeAndFind("eclipselink", "org.eclipse.persistence.jpa.PersistenceProvider", Map.of("eclipselink.weaving", "false"));
    }

    @Test
    public void openjpa() throws Exception {
        storeAndFind("openjpa", "org.apache.openjpa.persistence.PersistenceProviderImpl",
                Map.of("openjpa.RuntimeUnenhancedClasses", "supported", "openjpa.DynamicEnhancementAgent", "false"));
    }

    @Test
    public void hibernate() throws Exception {
        storeAndFind("hibernate", "org.hibernate.jpa.HibernatePersistenceProvider", Map.of());
    }

    private void storeAndFind(String feature, String providerClass, Map<String, String> properties) throws Exception {
        installAndAssertFeature("pax-jdbc-h2");
        installAndAssertFeature(feature);

        DataSourceFactory factory = getOsgiService(DataSourceFactory.class, "(osgi.jdbc.driver.class=org.h2.Driver)", 30000);
        Properties jdbc = new Properties();
        jdbc.setProperty(DataSourceFactory.JDBC_URL, "jdbc:h2:mem:" + feature + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        DataSource dataSource = factory.createDataSource(jdbc);

        assertEquals("AF3030", BookingPersistence.storeAndFind(providerClass, dataSource, properties));
    }

}
