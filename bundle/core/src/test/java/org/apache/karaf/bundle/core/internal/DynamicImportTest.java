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
package org.apache.karaf.bundle.core.internal;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

import static org.easymock.EasyMock.createMock;
import static org.easymock.EasyMock.replay;
import static org.easymock.EasyMock.verify;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DynamicImportTest {

    @Test
    public void testLocationKeepsValues() {
        String location = "file:/opt/my%20bundles/demo+1.jar";
        String packages = "org.foo.*,org.bar;version=\"[1,2)\"";
        String wires = "org.osgi.service.log,org.slf4j";

        String url = BundleServiceImpl.getDynamicImportLocation(location, packages, wires);

        assertTrue(url, url.startsWith("wrap:" + location + "$"));
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("Bundle-UpdateLocation", location);
        expected.put("DynamicImport-Package", packages);
        expected.put("Original-Wires", wires);
        expected.put("overwrite", "merge");
        assertEquals(expected, parseWrapInstructions(url));
    }

    @Test
    public void testLocationEncodesSeparators() {
        String packages = "org.foo&bar=baz%26";

        String url = BundleServiceImpl.getDynamicImportLocation("file:/tmp/demo.jar", packages, "");

        Map<String, String> instructions = parseWrapInstructions(url);
        assertEquals(packages, instructions.get("DynamicImport-Package"));
        assertEquals(4, instructions.size());
    }

    @Test
    public void testValidPackages() {
        for (String pkg : List.of(
                "*",
                "org.foo",
                "org.foo.*",
                "org.bar;version=\"[1.0,2.0)\"",
                "org.baz;bundle-symbolic-name=\"my-bundle\";bundle-version=\"[1,2)\"",
                "org.\u00e9t\u00e9.*")) {
            BundleServiceImpl.checkDynamicImportPackage(pkg);
        }
    }

    @Test
    public void testInvalidPackagesAreRefusedBeforeUpdate() {
        BundleContext bundleContext = createMock(BundleContext.class);
        Bundle bundle = createMock(Bundle.class);
        replay(bundleContext, bundle);
        BundleServiceImpl bundleService = new BundleServiceImpl(bundleContext);

        for (String pkg : List.of(
                "org.foo&bar",
                "org.foo$bar",
                "org.foo%26bar",
                "org.foo{bar}",
                "org.foo\nbar",
                "")) {
            try {
                bundleService.setDynamicImports(bundle, List.of("org.ok.*", pkg));
                fail("Expected an IllegalArgumentException for " + pkg);
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
        // the bundle has not been touched
        verify(bundleContext, bundle);
    }

    /*
     * Split the instructions of a wrap: URL the way pax-url-wrap does: on '&', then on the first '=',
     * and URL decode each value.
     */
    private static Map<String, String> parseWrapInstructions(String url) {
        String instructions = url.substring(url.indexOf('$') + 1);
        Map<String, String> result = new LinkedHashMap<>();
        for (String segment : instructions.split("&")) {
            int eq = segment.indexOf('=');
            result.put(segment.substring(0, eq), URLDecoder.decode(segment.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return result;
    }

}
