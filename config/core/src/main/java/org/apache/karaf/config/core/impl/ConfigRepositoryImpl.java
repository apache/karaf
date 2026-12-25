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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Dictionary;
import java.util.Enumeration;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.apache.felix.cm.json.io.Configurations;
import org.apache.felix.utils.properties.TypedProperties;
import org.apache.karaf.config.core.ConfigRepository;
import org.apache.karaf.util.PathUtils;
import org.osgi.framework.Constants;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ConfigRepositoryImpl implements ConfigRepository {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigRepositoryImpl.class);

    private static final String FILEINSTALL_FILE_NAME = "felix.fileinstall.filename";

    /**
     * The configuration properties that are not written to the backing file.
     */
    private static final List<String> NOT_STORED = Arrays.asList(Constants.SERVICE_PID, ConfigurationAdmin.SERVICE_FACTORYPID, FILEINSTALL_FILE_NAME);

    /**
     * How long to wait, at most, for the write back of a backing file to complete, and how often to read it again.
     */
    private static final long WRITE_BACK_TIMEOUT = 100;
    private static final long WRITE_BACK_POLL = 5;

    private ConfigurationAdmin configAdmin;

    public ConfigRepositoryImpl(ConfigurationAdmin configAdmin) {
        this.configAdmin = configAdmin;
    }

    @Override
    public void update(String pid, Map<String, Object> properties) throws IOException {
        update(pid, properties, "cfg");
    }

    /* (non-Javadoc)
     * @see org.apache.karaf.shell.config.impl.ConfigRepository#update(java.lang.String, java.util.Dictionary, boolean)
     */
    @Override
    public void update(String pid, Map<String, Object> properties, String suffix) throws IOException {
        try {
            LOGGER.trace("Updating configuration {}", pid);
            Configuration cfg = configAdmin.getConfiguration(pid, "?");
            Dictionary<String, Object> dict = cfg.getProperties();
            TypedProperties props = new TypedProperties();
            File file = getCfgFileFromProperties(dict);
            if (file != null) {
                checkStoredConfigFile(file);
                props = loadBackingFile(file, cfg);
                props.putAll(properties);
                props.keySet().retainAll(properties.keySet());
                props.remove(FILEINSTALL_FILE_NAME);
                store(props, file);
                props = asStored(props, file);
                props.put(FILEINSTALL_FILE_NAME, file.toURI().toString());
            } else {
                if (properties.containsKey(FILEINSTALL_FILE_NAME)) {
                    file = getCfgFileFromProperty(properties.get(FILEINSTALL_FILE_NAME));
                }
                if (file == null) {
                    file = generateConfigFilename(cfg, suffix);
                }
                checkConfigFile(cfg.getPid(), cfg.getFactoryPid(), file);
                props.putAll(properties);
                props.keySet().retainAll(properties.keySet());
                props.remove(FILEINSTALL_FILE_NAME);
                store(props, file);
                props.put(FILEINSTALL_FILE_NAME, file.toURI().toString());
            }
            cfg.update(new Hashtable<>(props));
        } catch (URISyntaxException e) {
            throw new IOException("Error updating config", e);
        }
    }
    
    private static File generateConfigFilename(Configuration cfg, String suffix) {
        final String pid = cfg.getPid();
        final String factoryPid = cfg.getFactoryPid();
        String fName;
        if(factoryPid!=null) {
            //pid = <factoryPid>.<identifier>
            String identifier = pid.substring(factoryPid.length()+1);
            fName = cfg.getFactoryPid() + "-"+identifier+ "."  + suffix;
        }
        else {
            fName = pid + "."  + suffix;
        }
        return new File(System.getProperty("karaf.etc"), fName);
    }

    /**
     * Ensure that a configuration is only written to its own file.
     *
     * <p>The target file is derived from caller-controlled input: a {@code felix.fileinstall.filename}
     * entry in the property map, the storage type (suffix), the PID or the factory alias. The file has to
     * be located inside {@code ${karaf.etc}}, use an extension the configuration installers load
     * ({@code .cfg}, {@code .config} or the JSON one), and be named after the PID (or, for a factory
     * configuration, after the factory PID), so that it can only hold this configuration.</p>
     *
     * <p>Staying inside {@code ${karaf.etc}} is not enough: the files reserved to more privileged users
     * live there too. Without the name check, a user allowed to update an ordinary configuration could
     * overwrite {@code etc/users.properties}, or the file of a PID they are not allowed to edit, such as
     * the command and JMX ACLs.</p>
     *
     * @param pid the PID of the configuration, or {@code null} for a factory configuration not created yet.
     * @param factoryPid the factory PID, or {@code null} if this is not a factory configuration.
     * @param file the file the configuration is about to be written to.
     */
    static void checkConfigFile(String pid, String factoryPid, File file) throws IOException {
        PathUtils.checkWithin(new File(System.getProperty("karaf.etc")), file);
        // resolve symbolic links and ".." segments, and the actual case on case-insensitive file systems
        String name = configName(file.getCanonicalFile().getName());
        boolean ownFile = name != null
                && (name.equals(pid)
                    || (factoryPid != null && name.length() > factoryPid.length() + 1 && name.startsWith(factoryPid + "-")));
        if (!ownFile) {
            throw new IOException("For security reasons, configuration "
                    + (pid != null ? pid : factoryPid) + " can't be stored in " + file
                    + ": the file has to be named after the " + (pid != null ? "PID" : "factory PID")
                    + " and use one of the " + configExtensions() + " extensions");
        }
    }

    /**
     * Ensure that the existing backing file of a configuration is a configuration file.
     *
     * <p>The file comes from the {@code felix.fileinstall.filename} property stored in the configuration,
     * not from the caller. It is not required to be named after the PID, as a configuration may have been
     * given a custom file name, nor to be inside {@code ${karaf.etc}}, as FileInstall also loads
     * configurations from other watched directories. But it has to use a configuration extension, so that a
     * stored value pointing to another kind of file (e.g. {@code etc/users.properties}) is never written.</p>
     *
     * @param file the backing file the configuration is about to be written to.
     */
    static void checkStoredConfigFile(File file) throws IOException {
        if (configName(file.getCanonicalFile().getName()) == null) {
            throw new IOException("For security reasons, configuration can't be stored in " + file
                    + ": the file has to use one of the " + configExtensions() + " extensions");
        }
    }

    /**
     * Ensure that a storage type (suffix) is one of the configuration file extensions.
     */
    private static void checkSuffix(String suffix) throws IOException {
        if (!configExtensions().contains(suffix)) {
            throw new IOException("Unsupported configuration type " + suffix
                    + ", it has to be one of " + configExtensions());
        }
    }

    /**
     * The file extensions loaded as configurations: the JSON one first, as it can contain the others.
     */
    private static List<String> configExtensions() {
        return Arrays.asList(JsonConfigInstaller.getExtension(), "cfg", "config");
    }

    /**
     * Return the configuration name (PID, or factory PID and alias) of a file name, or {@code null}
     * if the file is not a configuration file.
     */
    private static String configName(String fileName) {
        for (String extension : configExtensions()) {
            String ending = "." + extension;
            if (fileName.endsWith(ending) && fileName.length() > ending.length()) {
                return fileName.substring(0, fileName.length() - ending.length());
            }
        }
        return null;
    }

    /* (non-Javadoc)
     * @see org.apache.karaf.shell.config.impl.ConfigRepository#delete(java.lang.String)
     */
    @Override
    public void delete(String pid) throws Exception {
        LOGGER.trace("Deleting configuration {}", pid);
        Configuration configuration = configAdmin.getConfiguration(pid, null);
        configuration.delete();
    }

    @Override
    public boolean exists(String pid) throws Exception {
        Configuration[] configurations = configAdmin.listConfigurations("(service.pid=" + pid + ")");
        if (configurations == null || configurations.length == 0) {
            return false;
        }
        return true;
    }

    private File getCfgFileFromProperties(Dictionary<String, Object> properties) throws URISyntaxException, MalformedURLException {
        if (properties != null) {
            Object val = properties.get(FILEINSTALL_FILE_NAME);
            return getCfgFileFromProperty(val);
        }
        return null;
    }

    private File getCfgFileFromProperty(Object val) throws URISyntaxException, MalformedURLException {
        if (val instanceof URL) {
            return new File(((URL) val).toURI());
        }
        if (val instanceof URI) {
            return new File((URI) val);
        }
        if (val instanceof String) {
            return new File(new URL((String) val).toURI());
        }
        return null;
    }

    @Override
    public TypedProperties getConfig(String pid) throws IOException, InvalidSyntaxException {
        if (pid != null && configAdmin != null) {
            Configuration configuration = configAdmin.getConfiguration(pid, null);
            if (configuration != null) {
                TypedProperties tp = new TypedProperties();
                // the stored values: the processed ones would be saved by an edit
                Dictionary<String, Object> props = configuration.getProperties();
                if (props != null) {
                    File file;
                    try {
                        file = getCfgFileFromProperties(props);
                    } catch (URISyntaxException e) {
                        throw new IOException(e);
                    }
                    if (file != null && file.exists()) {
                        tp = loadBackingFile(file, configuration);

                        Object fileInstallFileName = props.get(FILEINSTALL_FILE_NAME);
                        if (fileInstallFileName != null && !"".equals(fileInstallFileName)) {
                            tp.put(FILEINSTALL_FILE_NAME, fileInstallFileName);
                        }

                    } else {
                        for (Enumeration<String> e = props.keys(); e.hasMoreElements();) {
                            String key = e.nextElement();
                            Object val = props.get(key);
                            tp.put(key, val);
                        }
                        tp.remove(Constants.SERVICE_PID);
                        tp.remove(ConfigurationAdmin.SERVICE_FACTORYPID);
                    }
                }
                return tp;
            }
        }
        return null;
    }

    @Override
    public String createFactoryConfiguration(String factoryPid, Map<String, Object> properties) throws IOException {
        return createFactoryConfiguration(factoryPid, null, properties, "cfg");
    }

    @Override
    public String createFactoryConfiguration(String factoryPid, Map<String, Object> properties, String suffix) throws IOException {
        return createFactoryConfiguration(factoryPid, null, properties, suffix);
    }

    @Override
    public String createFactoryConfiguration(String factoryPid, String alias, Map<String, Object> properties) throws IOException {
        return createFactoryConfiguration(factoryPid, alias, properties, "cfg");
    }

    @Override
    public String createFactoryConfiguration(String factoryPid, String alias, Map<String, Object> properties, String suffix) throws IOException {
        checkSuffix(suffix);
        File file = null;
        if (alias != null && !"".equals(alias.trim())) {
            file = new File(new File(System.getProperty("karaf.etc")), factoryPid + "-" + alias + "." + suffix);
            checkConfigFile(null, factoryPid, file);
        }
        Configuration config = configAdmin.createFactoryConfiguration(factoryPid, "?");
        TypedProperties props = new TypedProperties();
        if (file == null) {
            file = Files.createTempFile(new File(System.getProperty("karaf.etc")).toPath(), factoryPid + "-", "." + suffix).toFile();
        }
        props.putAll(properties);
        props.remove(FILEINSTALL_FILE_NAME);
        store(props, file);
        props.put(FILEINSTALL_FILE_NAME, file.toURI().toString());
        config.update(new Hashtable<>(props));
        return config.getPid();
    }

    @Override
    public ConfigurationAdmin getConfigAdmin() {
        return configAdmin;
    }

    static TypedProperties load(File file) throws IOException {
        TypedProperties props = new TypedProperties();
        if (file.toURI().toString().endsWith(".json")) {
            Hashtable<String, Object> configuration;
            // the reader is not closed by the configuration reader
            try (FileReader reader = new FileReader(file)) {
                configuration = Configurations.buildReader().build(reader).readConfiguration();
            }
            for (String key : configuration.keySet()) {
                props.put(key, configuration.get(key));
            }
        } else {
            props.load(file);
        }
        return props;
    }

    /**
     * Load the backing file of a configuration.
     *
     * <p>FileInstall (with {@code felix.fileinstall.enableConfigSave}) writes a configuration back to its file
     * asynchronously after each update, truncating the file first, as the JSON installer does when it can't replace
     * the file at once (see {@link ConfigFileWriter}). Read at that moment, the file is
     * empty or incomplete: properties are missing, and the last one read may be cut in the middle of its value (a
     * {@code test2=data2} line read as {@code test2} gives an empty value). Saving what was read would remove or
     * change these properties in both the file and the configuration, so the file is read again, for a short while,
     * until it holds every stored property of the configuration with its stored value.</p>
     *
     * <p>A property can also differ for good, when the file was edited and FileInstall did not load it yet, or when a
     * placeholder is not substituted as FileInstall does: after that short while, the value of the file is kept. A
     * property still missing is taken from the stored properties of the configuration, not from the processed ones,
     * which hold the values overridden by {@link KarafConfigurationPlugin}.</p>
     *
     * @param file the backing file.
     * @param configuration the configuration.
     */
    private TypedProperties loadBackingFile(File file, Configuration configuration) throws IOException {
        Dictionary<String, Object> stored = configuration.getProperties();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WRITE_BACK_TIMEOUT);
        TypedProperties props = readBackingFile(file, deadline);
        List<String> differing = differingKeys(props, stored);
        int reads = 1;
        while (!differing.isEmpty() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(WRITE_BACK_POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            props = readBackingFile(file, deadline);
            differing = differingKeys(props, stored);
            reads++;
        }
        if (differing.isEmpty()) {
            if (reads > 1) {
                LOGGER.debug("Configuration file {} was being written, read it {} times", file, reads);
            }
            return props;
        }
        List<String> missing = new ArrayList<>();
        for (String key : differing) {
            if (!props.containsKey(key)) {
                missing.add(key);
            }
        }
        LOGGER.debug("Configuration file {} differs from the configuration for the properties {}, taking the missing ones {} from the configuration",
                file, differing, missing);
        for (String key : missing) {
            props.put(key, stored.get(key));
        }
        return props;
    }

    /**
     * Read a backing file. A file that does not parse, as a JSON file being written, is read as empty.
     */
    TypedProperties readBackingFile(File file, long deadline) throws IOException {
        try {
            return load(file);
        } catch (RuntimeException e) {
            if (System.nanoTime() >= deadline) {
                LOGGER.warn("Can't read configuration file {}", file, e);
            }
            return new TypedProperties();
        }
    }

    /**
     * Return the stored properties of a configuration that the backing file lacks, or holds with another value.
     */
    private static List<String> differingKeys(TypedProperties props, Dictionary<String, Object> stored) {
        List<String> differing = new ArrayList<>();
        if (stored != null) {
            for (Enumeration<String> e = stored.keys(); e.hasMoreElements();) {
                String key = e.nextElement();
                if (!NOT_STORED.contains(key) && !holds(props, key, stored.get(key))) {
                    differing.add(key);
                }
            }
        }
        return differing;
    }

    private static boolean holds(TypedProperties props, String key, Object value) {
        try {
            return Objects.deepEquals(props.get(key), value);
        } catch (RuntimeException e) {
            // a value written as a typed one, but that does not parse
            return false;
        }
    }

    /**
     * Return the properties as they are read back once stored in the given file: placeholders substituted and typed
     * values parsed.
     *
     * <p>The file itself is not read again: FileInstall, or the JSON installer, may already be writing it back for a
     * previous update, and an empty or outdated content would then be pushed to the configuration.</p>
     */
    private static TypedProperties asStored(TypedProperties properties, File file) throws IOException {
        TypedProperties props = new TypedProperties();
        if (file.toURI().toString().endsWith(".json")) {
            StringWriter json = new StringWriter();
            Configurations.buildWriter().build(json).writeConfiguration(new Hashtable<>(properties));
            Hashtable<String, Object> configuration = Configurations.buildReader().build(new StringReader(json.toString())).readConfiguration();
            for (String key : configuration.keySet()) {
                props.put(key, configuration.get(key));
            }
        } else {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            properties.save(content);
            props.load(new ByteArrayInputStream(content.toByteArray()));
        }
        return props;
    }

    /**
     * Store the properties in a configuration file, replacing it at once: see {@link ConfigFileWriter}.
     */
    void store(TypedProperties properties, File file) throws IOException {
        if (file.toURI().toString().endsWith(".json")) {
            ConfigFileWriter.writeJson(file, new Hashtable<>(properties));
        } else {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            properties.save(content);
            ConfigFileWriter.write(file, content.toByteArray());
        }
    }

}
