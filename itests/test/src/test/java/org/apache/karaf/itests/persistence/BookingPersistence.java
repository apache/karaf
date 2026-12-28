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

import java.net.URL;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.PersistenceProvider;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.PersistenceUnitTransactionType;
import org.osgi.framework.FrameworkUtil;

/**
 * Separate from {@link PersistenceTest} because jakarta.persistence is not available until the feature is installed.
 */
class BookingPersistence {

    private BookingPersistence() {
    }

    static String storeAndFind(String providerClass, DataSource dataSource, Map<String, String> properties) throws Exception {
        PersistenceProvider provider = (PersistenceProvider) Class.forName(providerClass).getConstructor().newInstance();
        try (EntityManagerFactory factory = provider.createContainerEntityManagerFactory(
                new UnitInfo(providerClass, dataSource, properties), Collections.emptyMap())) {
            // Jakarta Persistence 3.2 methods
            factory.runInTransaction(em -> em.persist(new Booking(1, "AF3030")));
            // OpenJPA 4.2.0 requires callInTransaction() to return an entity
            Booking booking = factory.callInTransaction(em ->
                    em.createQuery("select b from Booking b where b.id = 1", Booking.class).getSingleResult());
            return booking.getFlight();
        }
    }

    private static class UnitInfo implements PersistenceUnitInfo {

        private final String providerClass;
        private final DataSource dataSource;
        private final Properties properties = new Properties();

        UnitInfo(String providerClass, DataSource dataSource, Map<String, String> properties) {
            this.providerClass = providerClass;
            this.dataSource = dataSource;
            this.properties.putAll(properties);
            this.properties.setProperty("jakarta.persistence.schema-generation.database.action", "create");
        }

        @Override
        public String getPersistenceUnitName() {
            return "booking";
        }

        @Override
        public String getPersistenceProviderClassName() {
            return providerClass;
        }

        @Override
        public String getScopeAnnotationName() {
            return null;
        }

        @Override
        public List<String> getQualifierAnnotationNames() {
            return Collections.emptyList();
        }

        @Override
        public PersistenceUnitTransactionType getTransactionType() {
            return PersistenceUnitTransactionType.RESOURCE_LOCAL;
        }

        @Override
        public DataSource getJtaDataSource() {
            return null;
        }

        @Override
        public DataSource getNonJtaDataSource() {
            return dataSource;
        }

        @Override
        public List<String> getMappingFileNames() {
            return Collections.emptyList();
        }

        @Override
        public List<URL> getJarFileUrls() {
            return Collections.emptyList();
        }

        @Override
        public URL getPersistenceUnitRootUrl() {
            return FrameworkUtil.getBundle(Booking.class).getEntry("/");
        }

        @Override
        public List<String> getManagedClassNames() {
            return Collections.singletonList(Booking.class.getName());
        }

        @Override
        public boolean excludeUnlistedClasses() {
            return true;
        }

        @Override
        public SharedCacheMode getSharedCacheMode() {
            return SharedCacheMode.UNSPECIFIED;
        }

        @Override
        public ValidationMode getValidationMode() {
            return ValidationMode.NONE;
        }

        @Override
        public Properties getProperties() {
            return properties;
        }

        @Override
        public String getPersistenceXMLSchemaVersion() {
            return "3.2";
        }

        @Override
        public ClassLoader getClassLoader() {
            return Booking.class.getClassLoader();
        }

        @Override
        public void addTransformer(ClassTransformer transformer) {
            // the entity is already loaded
        }

        @Override
        public ClassLoader getNewTempClassLoader() {
            return getClassLoader();
        }

    }

}
