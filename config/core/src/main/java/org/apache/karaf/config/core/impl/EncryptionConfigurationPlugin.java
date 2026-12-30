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
package org.apache.karaf.config.core.impl;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Dictionary;
import java.util.List;

import org.osgi.framework.Constants;
import org.osgi.framework.ServiceReference;
import org.osgi.service.cm.ConfigurationPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decrypts the encrypted values of a configuration before it is given to the bundle using it.
 */
public class EncryptionConfigurationPlugin implements ConfigurationPlugin {

    public static final String PLUGIN_ID = "org.apache.karaf.config.encryption.plugin";
    /** After the interpolation and the overrides, which can provide encrypted values. */
    public static final int PLUGIN_RANKING = 600;

    private static final Logger LOGGER = LoggerFactory.getLogger(EncryptionConfigurationPlugin.class);

    private final ConfigEncryptionImpl encryption;

    public EncryptionConfigurationPlugin(ConfigEncryptionImpl encryption) {
        this.encryption = encryption;
    }

    @Override
    public void modifyConfiguration(ServiceReference<?> reference, Dictionary<String, Object> properties) {
        for (String key : Collections.list(properties.keys())) {
            Object value = properties.get(key);
            try {
                Object decrypted = decrypt(value);
                if (decrypted != value) {
                    properties.put(key, decrypted);
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.error("Can't decrypt the property {} of the configuration {}: {}", key,
                        properties.get(Constants.SERVICE_PID), e.getMessage());
            }
        }
    }

    /**
     * Return the decrypted value, or the same object if there is nothing to decrypt.
     */
    private Object decrypt(Object value) throws IOException {
        if (value instanceof String && ConfigEncryptionImpl.isEncrypted((String) value)) {
            return encryption.decrypt((String) value);
        }
        if (value instanceof String[]) {
            String[] values = ((String[]) value).clone();
            boolean changed = false;
            for (int i = 0; i < values.length; i++) {
                Object decrypted = decrypt(values[i]);
                changed |= decrypted != values[i];
                values[i] = (String) decrypted;
            }
            return changed ? values : value;
        }
        if (value instanceof Collection) {
            List<Object> values = new ArrayList<>();
            boolean changed = false;
            for (Object element : (Collection<?>) value) {
                Object decrypted = decrypt(element);
                changed |= decrypted != element;
                values.add(decrypted);
            }
            return changed ? values : value;
        }
        return value;
    }

}
