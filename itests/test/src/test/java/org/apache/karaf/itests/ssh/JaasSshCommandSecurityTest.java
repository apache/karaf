/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.karaf.itests.ssh;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

/**
 * This test exercises the Shell Command ACL for the jaas scope commands as defined in
 * /framework/src/main/resources/resources/etc/org.apache.karaf.command.acl.jaas.cfg
 */
public class JaasSshCommandSecurityTest extends SshCommandTestBase {
    
        
    @Test
    public void testJaasCommandSecurityViaSsh() throws Exception {
        // Skip on Windows where PTY output can be garbled,
        // when upgrading to Junit5, this can be replaced with @DisabledOnOs(OS.WINDOWS)
        // TODO: remove this once we have a better solution for PTY output on Windows

        String vieweruser = "viewer" + System.nanoTime() + "_jaas";

        addViewer(vieweruser);

        String userName = "XXX" + System.nanoTime();
        assertCommand(vieweruser, "jaas:realm-manage --realm karaf;" +
        		"jaas:user-add " + userName + " pwd;" +
				"jaas:update", Result.NOT_FOUND);
        String r = assertCommand(vieweruser, "jaas:realm-manage --realm karaf;" +
				"jaas:user-list", Result.OK);
        assertFalse("The viewer should not have the credentials to add the new user",
                r.contains(userName));

        assertCommand("karaf", "jaas:realm-manage --realm karaf;" +
                "jaas:user-add " + userName + " pwd;" +
                "jaas:update", Result.OK);
        String r2 = assertCommand(vieweruser, "jaas:realm-manage --realm karaf;" +
                "jaas:user-list", Result.OK);
        assertTrue("The admin user should have the rights to add the new user",
                r2.contains(userName));
    }

    @Test
    public void testJaasRealmAddCommandSecurityViaSsh() throws Exception {
        String vieweruser = "viewer" + System.nanoTime() + "_jaasrealm";
        addViewer(vieweruser);

        // jaas:realm-add registers the realm at once, there is no jaas:update step
        String viewerRealm = "viewerrealm" + System.nanoTime();
        assertCommand(vieweruser, "jaas:realm-add " + viewerRealm + " " + PROPERTIES_LOGIN_MODULE
                + " users etc/users.properties", Result.NOT_FOUND);
        String r = assertCommand(vieweruser, "jaas:realm-list --no-format", Result.OK);
        assertFalse("The viewer should not be able to add a realm", r.contains(viewerRealm));

        String adminRealm = "adminrealm" + System.nanoTime();
        assertCommand("karaf", "jaas:realm-add " + adminRealm + " " + PROPERTIES_LOGIN_MODULE
                + " users etc/users.properties", Result.OK);
        String r2 = assertCommand(vieweruser, "jaas:realm-list --no-format", Result.OK);
        assertTrue("The admin user should be able to add a realm", r2.contains(adminRealm));

        // jaas:module-add changes a realm added by jaas:realm-add at once too
        assertCommand(vieweruser, "jaas:realm-manage --realm " + adminRealm + ";"
                + "jaas:module-add " + KEYSTORE_LOGIN_MODULE, Result.NOT_FOUND);
        String r3 = assertCommand(vieweruser, "jaas:realm-list --no-format", Result.OK);
        assertFalse("The viewer should not be able to add a login module", r3.contains(KEYSTORE_LOGIN_MODULE));

        assertCommand("karaf", "jaas:realm-manage --realm " + adminRealm + ";"
                + "jaas:module-add " + KEYSTORE_LOGIN_MODULE, Result.OK);
        String r4 = assertCommand(vieweruser, "jaas:realm-list --no-format", Result.OK);
        assertTrue("The admin user should be able to add a login module", r4.contains(KEYSTORE_LOGIN_MODULE));
    }

    private static final String PROPERTIES_LOGIN_MODULE = "org.apache.karaf.jaas.modules.properties.PropertiesLoginModule";

    // jaas:module-add checks that the class is visible to the jaas command bundle: com.sun.* is boot delegated
    private static final String KEYSTORE_LOGIN_MODULE = "com.sun.security.auth.module.KeyStoreLoginModule";
}
