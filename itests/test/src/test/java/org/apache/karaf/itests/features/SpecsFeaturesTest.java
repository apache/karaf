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
package org.apache.karaf.itests.features;

import static org.junit.Assert.assertNotNull;

import java.io.StringReader;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.apache.karaf.features.FeaturesService;
import org.apache.karaf.itests.BaseTest;
import org.junit.Ignore;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ops4j.pax.exam.junit.PaxExam;
import org.ops4j.pax.exam.spi.reactors.ExamReactorStrategy;
import org.ops4j.pax.exam.spi.reactors.PerClass;
import org.osgi.framework.Bundle;
import org.xml.sax.InputSource;

@RunWith(PaxExam.class)
@ExamReactorStrategy(PerClass.class)
public class SpecsFeaturesTest extends BaseTest {

    @Test
    public void installAsmFeature() throws Exception {
        installAssertAndUninstallFeatures("asm");
    }

    @Test
    public void installSpiflyFeature() throws Exception {
        installAssertAndUninstallFeatures("spifly");
    }

    @Test
    public void installJakartaAnnotationFeature() throws Exception {
        installAssertAndUninstallFeatures("jakarta.annotation");
    }

    @Test
    public void installActivationFeature() throws Exception {
        installAssertAndUninstallFeatures("activation");
    }

    @Test
    public void installJaxbFeature() throws Exception {
        installAssertAndUninstallFeatures("jaxb");
    }

    @Test
    public void compileSchemaWithXjcFromJaxbFeature() throws Exception {
        // the jaxb feature bundles are dependencies: XJC is only installed when something imports it
        Map<String, Set<String>> requirements = Collections.singletonMap(FeaturesService.ROOT_REGION,
                new HashSet<>(Arrays.asList("feature:jaxb",
                        "requirement:osgi.wiring.package;filter:=\"(osgi.wiring.package=com.sun.tools.xjc.api)\"")));
        EnumSet<FeaturesService.Option> options = EnumSet.of(FeaturesService.Option.NoAutoRefreshBundles);
        featureService.addRequirements(requirements, options);
        ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        try {
            Bundle xjc = Arrays.stream(bundleContext.getBundles())
                    .filter(bundle -> bundle.getLocation().startsWith("wrap:mvn:org.glassfish.jaxb/jaxb-xjc/"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("XJC is not installed"));
            // like JaxbUtil, set the context class loader so that JAXB finds its implementation
            Thread.currentThread().setContextClassLoader(getClass().getClassLoader());

            Class<?> schemaCompilerClass = xjc.loadClass("com.sun.tools.xjc.api.SchemaCompiler");
            Object compiler = xjc.loadClass("com.sun.tools.xjc.api.XJC").getMethod("createSchemaCompiler").invoke(null);
            InputSource schema = new InputSource(new StringReader(XJC_SCHEMA));
            schema.setSystemId("urn:xjc:person.xsd");
            schemaCompilerClass.getMethod("parseSchema", InputSource.class).invoke(compiler, schema);
            Object model = schemaCompilerClass.getMethod("bind").invoke(compiler);
            assertNotNull("XJC failed to bind the schema", model);

            Method generateCode = Arrays.stream(xjc.loadClass("com.sun.tools.xjc.api.S2JJAXBModel").getMethods())
                    .filter(method -> method.getName().equals("generateCode"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("S2JJAXBModel.generateCode not found"));
            Object codeModel = generateCode.invoke(model, null, null);
            assertNotNull("XJC failed to generate the code", codeModel);
            Method getClass = codeModel.getClass().getMethod("_getClass", String.class);
            for (String generated : Arrays.asList("xjc.Person", "xjc.Address", "xjc.Color", "xjc.ObjectFactory")) {
                assertNotNull(generated + " was not generated", getClass.invoke(codeModel, generated));
            }
        } finally {
            Thread.currentThread().setContextClassLoader(tccl);
            featureService.removeRequirements(requirements, options);
        }
    }

    // covers the customization (annotation), enumeration and schema fragment javadoc code paths
    private static final String XJC_SCHEMA =
            "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' xmlns:p='urn:xjc' targetNamespace='urn:xjc'"
            + " elementFormDefault='qualified'>"
            + "<xs:annotation><xs:documentation>XJC test schema</xs:documentation></xs:annotation>"
            + "<xs:simpleType name='color'><xs:restriction base='xs:string'>"
            + "<xs:enumeration value='red'/><xs:enumeration value='green'/></xs:restriction></xs:simpleType>"
            + "<xs:complexType name='address'><xs:sequence>"
            + "<xs:element name='city' type='xs:string'/></xs:sequence></xs:complexType>"
            + "<xs:element name='person'><xs:complexType><xs:sequence>"
            + "<xs:element name='name' type='xs:string'/><xs:element name='age' type='xs:int'/>"
            + "<xs:element name='color' type='p:color'/><xs:element name='address' type='p:address'/>"
            + "</xs:sequence></xs:complexType></xs:element></xs:schema>";

    @Test
    public void installJwsFeature() throws Exception {
        installAssertAndUninstallFeatures("jws");
    }

    @Test
    public void installJaxrsFeature() throws Exception {
        installAssertAndUninstallFeatures("jaxrs");
    }

    @Test
    public void installJaxwsFeature() throws Exception {
        installAssertAndUninstallFeatures("jaxws");
    }

    @Test
    public void installMailFeature() throws Exception {
        installAssertAndUninstallFeatures("mail");
    }

    @Test
    public void installJacksonFeature() throws Exception {
        installAssertAndUninstallFeatures("jackson");
    }

    @Test
    public void installJacksonJaxrsFeature() throws Exception {
        installAndAssertFeature("jackson-jaxrs");
        assertBundleInstalled("com.fasterxml.jackson.jakarta.rs.jackson-jakarta-rs-json-provider");
        assertBundleInstalled("jakarta.ws.rs-api");
    }

    @Test
    public void installJacksonJaxrs218Feature() throws Exception {
        installAndAssertFeature("jackson-jaxrs/2.18.8");
        assertBundleInstalled("com.fasterxml.jackson.jaxrs.jackson-jaxrs-json-provider");
    }

    @Test
    public void installStaxFeature() throws Exception {
        installAssertAndUninstallFeatures("stax");
    }

    @Test
    public void installStax2Feature() throws Exception {
        installAssertAndUninstallFeatures("stax2");
    }

    @Test
    public void installSaajFeature() throws Exception {
        installAssertAndUninstallFeatures("saaj");
    }

    @Test
    public void installNamespaceFeature() throws Exception {
        installAssertAndUninstallFeatures("namespace");
    }

    @Test
    public void installUtilFeature() throws Exception {
        installAssertAndUninstallFeatures("util");
    }

    @Test
    public void installConverterFeature() throws Exception {
        installAssertAndUninstallFeatures("converter");
    }

    @Test
    public void installXBeanFeature() throws Exception {
        installAssertAndUninstallFeatures("xbean");
    }

    @Test
    public void installGroovyFeature() throws Exception {
        installAssertAndUninstallFeatures("groovy");
    }

}
