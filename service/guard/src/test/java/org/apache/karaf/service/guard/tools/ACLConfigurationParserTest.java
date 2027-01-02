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
package org.apache.karaf.service.guard.tools;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Properties;

import org.apache.karaf.service.guard.tools.ACLConfigurationParser.Specificity;
import org.junit.Test;

public class ACLConfigurationParserTest {
    @Test
    public void testParseRoles() {
        assertEquals(Collections.singletonList("some_role"),
                ACLConfigurationParser.parseRoles(" some_role   "));
        assertEquals(Arrays.asList("a","b","C"),
                ACLConfigurationParser.parseRoles("a,b,C"));
        assertEquals(Collections.emptyList(),
                ACLConfigurationParser.parseRoles("# test comment"));
    }

    @Test
    public void testGetRolesForInvocation() {
        Dictionary<String, Object> config = new Hashtable<>();
        config.put("foo", "r1, r2");
        config.put("bar(java.lang.String, int)[/aa/,/42/]", "ra");
        config.put("bar(java.lang.String, int)[/bb/,/42/]", "rb");
        config.put("bar(java.lang.String, int)[\"cc\", \"17\"]", "rc");
        config.put("bar(java.lang.String, int)", "rd");
        config.put("bar(java.lang.String)", "re");
        config.put("bar", "rf");
        config.put("ba*", "rg #Wildcard");

        List<String> roles1 = new ArrayList<>();
        assertEquals(Specificity.NAME_MATCH,
                ACLConfigurationParser.getRolesForInvocation("foo", new Object [] {}, new String [] {}, config, roles1));
        assertEquals(Arrays.asList("r1", "r2"), roles1);

        List<String> roles2 = new ArrayList<>();
        assertEquals(Specificity.NAME_MATCH,
                ACLConfigurationParser.getRolesForInvocation("foo", new Object [] {"test"}, new String [] {"java.lang.String"}, config, roles2));
        assertEquals(Arrays.asList("r1", "r2"), roles2);

        List<String> roles3 = new ArrayList<>();
        assertEquals(Specificity.NO_MATCH,
                ACLConfigurationParser.getRolesForInvocation("test", new Object [] {}, new String [] {}, config, roles3));
        assertEquals(0, roles3.size());

        List<String> roles4 = new ArrayList<>();
        assertEquals(Specificity.ARGUMENT_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {"aa", 42}, new String [] {"java.lang.String", "int"}, config, roles4));
        assertEquals(Collections.singletonList("ra"), roles4);

        List<String> roles5 = new ArrayList<>();
        assertEquals(Specificity.ARGUMENT_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {"bb", 42}, new String [] {"java.lang.String", "int"}, config, roles5));
        assertEquals(Collections.singletonList("rb"), roles5);

        List<String> roles6 = new ArrayList<>();
        assertEquals(Specificity.ARGUMENT_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {"cc", 17}, new String [] {"java.lang.String", "int"}, config, roles6));
        assertEquals(Collections.singletonList("rc"), roles6);

        List<String> roles7 = new ArrayList<>();
        assertEquals(Specificity.SIGNATURE_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {"aaa", 42}, new String [] {"java.lang.String", "int"}, config, roles7));
        assertEquals(Collections.singletonList("rd"), roles7);

        List<String> roles8 = new ArrayList<>();
        assertEquals(Specificity.SIGNATURE_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {"aa"}, new String [] {"java.lang.String"}, config, roles8));
        assertEquals(Collections.singletonList("re"), roles8);

        List<String> roles9 = new ArrayList<>();
        assertEquals(Specificity.NAME_MATCH,
                ACLConfigurationParser.getRolesForInvocation("bar", new Object [] {42}, new String [] {"int"}, config, roles9));
        assertEquals(Collections.singletonList("rf"), roles9);

        List<String> roles10 = new ArrayList<>();
        assertEquals(Specificity.WILDCARD_MATCH,
                ACLConfigurationParser.getRolesForInvocation("barr", new Object [] {42}, new String [] {"int"}, config, roles10));
        assertEquals(Collections.singletonList("rg"), roles10);
    }

    @Test
    public void testSystemCommandRules() throws Exception {
        Dictionary<String, Object> config = load(
                "framework[/[^a-zA-Z0-9]*/] = viewer           # viewer can obtain the current OSGi framework",
                "framework = admin                             # admin can set the OSGi framework or enable/disable debug",
                "name[/../] = viewer                           # viewer can obtain the instance name (no argument, i.e. [])",
                "name = admin                                  # admin can change the instance name",
                "start-level[/.*[1-9][0-9][0-9]+.*/] = manager # manager can set startlevels above 100",
                "start-level[/../] = viewer                    # viewer can obtain the current start level (no argument, i.e. [])",
                "start-level = admin                           # admin can set any start level, including < 100");

        assertCommandRole("viewer", config, "framework");
        for (String arg : Arrays.asList("equinox", "felix", "-debug", "-nodebug", "--enable-debug", "--disable-debug")) {
            assertCommandRole("admin", config, "framework", arg);
        }
        assertCommandRole("admin", config, "framework", "-debug", "equinox");

        assertCommandRole("viewer", config, "name");
        for (String arg : Arrays.asList("a", "0", "_", "\u00e9", "new-name", " ")) {
            assertCommandRole("admin", config, "name", arg);
        }

        assertCommandRole("viewer", config, "start-level");
        // the rules for manager and viewer only match the expected values
        for (String arg : Arrays.asList("0", "1", "99", "010", "-1", "\u0661", "\u0661\u0660", "\uff11\uff10")) {
            assertCommandRole("admin", config, "start-level", arg);
        }
        for (String arg : Arrays.asList("100", "105", "150", "1000")) {
            assertCommandRole("manager", config, "start-level", arg);
        }
    }

    @Test
    public void testBundleCommandRules() throws Exception {
        Dictionary<String, Object> config = load(
                "dynamic-import = manager",
                "load-test = admin",
                "resolve = manager",
                "start-level[/[^,]*/] = manager                                          # manager can obtain the start level of a bundle",
                "start-level[/.*,[^0-9,-]*0*([5-9][0-9]|[1-9][0-9][0-9]+)./] = manager   # manager can set start levels from 50",
                "start-level = admin                                                     # admin can set any start level");

        assertCommandRole("manager", config, "dynamic-import", "999");
        assertCommandRole("manager", config, "resolve");
        assertCommandRole("admin", config, "load-test");

        assertCommandRole("manager", config, "start-level", "999");
        assertCommandRole("manager", config, "start-level", "--context", "0", "999", "100");
        for (String level : Arrays.asList("50", "80", "99", "100", "1000", "+50", "050")) {
            assertCommandRole("manager", config, "start-level", "999", level);
        }
        for (String level : Arrays.asList("0", "5", "40", "49", "040", "049", "0049", "+40", "-5", "-50", "-100", "40.0",
                "\u0664\u0660", "4\u0660", "\uff14\uff10")) {
            assertCommandRole("admin", config, "start-level", "999", level);
        }
        assertCommandRole("admin", config, "start-level", "100", "40");
        assertCommandRole("admin", config, "start-level", "--context", "100", "999", "40");
    }

    @Test
    public void testBundleMBeanStartLevelRules() throws Exception {
        Dictionary<String, Object> config = load(
                "setStartLevel(java.lang.String,int)[/([1-4])?[0-9]/,/.*/] = admin",
                "setStartLevel(java.lang.String,int)[/.*/,/-.*|([1-4])?[0-9]/] = admin",
                "setStartLevel = manager");

        for (int level : new int[] {50, 80, 100, 1000}) {
            assertEquals(Collections.singletonList("manager"), startLevelRoles(config, "60", level));
            assertEquals(Collections.singletonList("admin"), startLevelRoles(config, "10", level));
        }
        for (int level : new int[] {-100, -5, 0, 5, 40, 49}) {
            assertEquals(Collections.singletonList("admin"), startLevelRoles(config, "60", level));
        }
    }

    @Test
    public void testArgumentRuleWithLineBreak() throws Exception {
        // an argument rule that reserves a command to admin must keep applying when one of the
        // arguments contains a line break, otherwise a line break lets the less specific rule win
        Dictionary<String, Object> config = load(
                "alias[/.*(-p|--persist).*/] = admin",
                "alias = viewer",
                "repo-remove[/.*[-][u].*/] = admin",
                "repo-remove = viewer");

        assertCommandRole("viewer", config, "alias", "foo = { echo foo }");
        assertCommandRole("admin", config, "alias", "-p", "foo = { echo foo }");
        assertCommandRole("admin", config, "alias", "-p", "foo = foo\necho injected");
        assertCommandRole("admin", config, "alias", "foo = foo\necho injected", "--persist");

        assertCommandRole("viewer", config, "repo-remove", "my-repo");
        assertCommandRole("admin", config, "repo-remove", "-u", "my-repo");
        assertCommandRole("admin", config, "repo-remove", "-u", "my-repo", "version\n");
    }

    private static List<String> startLevelRoles(Dictionary<String, Object> config, String bundleId, int level) {
        List<String> roles = new ArrayList<>();
        ACLConfigurationParser.getRolesForInvocation("setStartLevel", new Object[] { bundleId, level },
                new String[] { "java.lang.String", "int" }, config, roles);
        return roles;
    }

    private static void assertCommandRole(String expectedRole, Dictionary<String, Object> config, String command, String... args) {
        // the shell checks the string representation of the arguments list
        String arguments = Arrays.asList(args).toString();
        List<String> roles = new ArrayList<>();
        ACLConfigurationParser.getRolesForInvocation(command, new Object[] { arguments }, null, config, roles);
        assertEquals(command + " " + arguments, Collections.singletonList(expectedRole), roles);
    }

    // go through the properties format, as a key is ended by the first space
    private static Dictionary<String, Object> load(String... lines) throws IOException {
        Properties properties = new Properties();
        properties.load(new StringReader(String.join("\n", lines)));
        Dictionary<String, Object> config = new Hashtable<>();
        for (String key : properties.stringPropertyNames()) {
            config.put(key, properties.getProperty(key));
        }
        return config;
    }
}
