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

import jakarta.servlet.Servlet;
import org.apache.karaf.http.core.BalancingPolicy;
import org.apache.karaf.http.core.Proxy;
import org.apache.karaf.http.core.ProxyService;
import org.apache.karaf.http.core.internal.proxy.ProxyServlet;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class ProxyServiceImpl implements ProxyService {

    private static Logger LOG = LoggerFactory.getLogger(ProxyServiceImpl.class.getName());

    protected static final String CONFIGURATION_PID = "org.apache.karaf.http";
    protected static final String CONFIGURATION_KEY = "proxies";

    private ConfigurationAdmin configurationAdmin;
    private BundleContext bundleContext;
    private Map<String, Proxy> proxies;
    private Map<String, ServiceRegistration<Servlet>> registrations;

    public ProxyServiceImpl(ConfigurationAdmin configurationAdmin, BundleContext bundleContext) {
        this.configurationAdmin = configurationAdmin;
        this.bundleContext = bundleContext;
        this.proxies = new HashMap<>();
        this.registrations = new HashMap<>();
        try {
            Configuration configuration = configurationAdmin.getConfiguration(CONFIGURATION_PID, null);
            if (configuration != null) {
                update(configuration.getProcessedProperties(null));
            }
        } catch (Exception e) {
            LOG.error("Can't load proxies", e);
        }
    }

    @Override
    public Map<String, Proxy> getProxies() {
        return proxies;
    }

    @Override
    public Collection<String> getBalancingPolicies() throws Exception {
        ArrayList<String> balancingPolicies = new ArrayList<>();
        Collection<ServiceReference<BalancingPolicy>> serviceReferences = bundleContext.getServiceReferences(BalancingPolicy.class, null);
        for (ServiceReference serviceReference : serviceReferences) {
            if (serviceReference.getProperty("type") != null) {
                balancingPolicies.add(serviceReference.getProperty("type").toString());
            }
        }
        return balancingPolicies;
    }

    @Override
    public void addProxy(String url, String proxyTo, String balancingProxy) throws Exception {
        validateUrl(url);
        Proxy proxy = new Proxy(url, proxyTo, balancingProxy);
        addProxyInternal(proxy);
        updateConfiguration();
    }

    @Override
    public void removeProxy(String url) throws Exception {
        LOG.debug("removing proxy {}", url);
        ServiceRegistration<Servlet> registration = registrations.remove(url);
        if (registration != null) {
            registration.unregister();
        }
        proxies.remove(url);
        updateConfiguration();
    }

    @Override
    public void update(Dictionary<String, ?> properties) {
        LOG.debug("update proxies");
        if (properties == null) {
            return;
        }
        if (properties.get(CONFIGURATION_KEY) != null && (properties.get(CONFIGURATION_KEY) instanceof String[])) {
            String[] proxiesArray = (String[]) properties.get(CONFIGURATION_KEY);
            for (String proxyString : proxiesArray) {
                String[] proxySplit = proxyString.split(" ");
                if (proxySplit.length == 3) {
                    String url = proxySplit[0].trim();
                    validateUrl(url);
                    String proxyTo = proxySplit[1].trim();
                    String balancingPolicy = proxySplit[2].trim();
                    if (!proxies.containsKey(url)) {
                        if (balancingPolicy.equals("null")) {
                            balancingPolicy = null;
                        }
                        Proxy proxy = new Proxy(url, proxyTo, balancingPolicy);
                        addProxyInternal(proxy);
                    }
                }
                else {
                    LOG.error("Incorrect configuration line {}", proxyString);
                }
            }
        }
    }

    private void addProxyInternal(Proxy proxy) {
        if (proxy.getBalancingPolicy() != null) {
            LOG.debug("Adding {} proxy to {} ({})", proxy.getUrl(), proxy.getProxyTo(), proxy.getBalancingPolicy());
        } else {
            LOG.debug("Adding {} proxy to {}", proxy.getUrl(), proxy.getProxyTo());
        }
        try {
            ProxyServlet proxyServlet = new ProxyServlet();
            proxyServlet.setProxyTo(proxy.getProxyTo());
            if (proxy.getBalancingPolicy() != null) {
                Collection<ServiceReference<BalancingPolicy>> serviceReferences = bundleContext.getServiceReferences(BalancingPolicy.class, "(type=" + proxy.getBalancingPolicy() + ")");
                if (serviceReferences != null && serviceReferences.size() == 1) {
                    BalancingPolicy balancingPolicy = bundleContext.getService(serviceReferences.iterator().next());
                    proxyServlet.setBalancingPolicy(balancingPolicy);
                }
            }
            Hashtable<String, String> props = new Hashtable<>();
            props.put("osgi.http.whiteboard.servlet.name", getUniqueServletName(proxy));
            props.put("osgi.http.whiteboard.servlet.pattern", proxy.getUrl() + "/*");
            ServiceRegistration<Servlet> registration = bundleContext.registerService(Servlet.class, proxyServlet, props);
            registrations.put(proxy.getUrl(), registration);
            proxies.put(proxy.getUrl(), proxy);
        } catch (Exception e) {
            LOG.error("Can't add {} proxy to {}", proxy.getUrl(), proxy.getProxyTo(), e);
        }
    }

    private void updateConfiguration() {
        try {
            // get configuration
            Configuration configuration = configurationAdmin.getConfiguration(CONFIGURATION_PID);
            Dictionary<String, Object> configurationProperties = configuration.getProperties();
            if (configurationProperties == null) {
                configurationProperties = new Hashtable<>();
            }
            // the proxies hold the processed values: keep the stored line of the ones that did not change
            Map<String, String> storedLines = getStoredLines(configurationProperties, configuration.getProcessedProperties(null));
            List<String> lines = new ArrayList<>();
            for (Map.Entry<String, Proxy> entry : proxies.entrySet()) {
                String line = entry.getKey() + " " + entry.getValue().getProxyTo() + " " + entry.getValue().getBalancingPolicy();
                lines.add(storedLines.getOrDefault(line, line));
            }
            configurationProperties.put(CONFIGURATION_KEY, lines.toArray(new String[0]));
            configuration.update(configurationProperties);
        } catch (Exception e) {
            LOG.error("unable to update http proxy from configuration", e);
        }
    }

    /**
     * Return the stored line of each processed one.
     */
    private static Map<String, String> getStoredLines(Dictionary<String, Object> stored, Dictionary<String, Object> processed) {
        Map<String, String> lines = new HashMap<>();
        Object storedValue = stored.get(CONFIGURATION_KEY);
        Object processedValue = processed != null ? processed.get(CONFIGURATION_KEY) : null;
        if (storedValue instanceof String[] && processedValue instanceof String[]) {
            String[] storedArray = (String[]) storedValue;
            String[] processedArray = (String[]) processedValue;
            // another length means that the whole value is overridden
            if (storedArray.length == processedArray.length) {
                for (int i = 0; i < storedArray.length; i++) {
                    lines.put(processedArray[i], storedArray[i]);
                }
            }
        }
        return lines;
    }

    private void validateUrl(String url)
    {
        if (url == null || !url.startsWith("/"))
        {
            throw new IllegalArgumentException("Proxy URL does not start with '/': " + url);
        }
    }

    private String getUniqueServletName(Proxy proxy)
    {
        return proxy.getUrl().substring(1);
    }
}
