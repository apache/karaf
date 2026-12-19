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
package org.apache.karaf.features.command;

import org.apache.karaf.features.BundleInfo;
import org.apache.karaf.features.Feature;
import org.apache.karaf.features.FeaturesService;
import org.apache.karaf.features.Repository;
import org.apache.karaf.features.command.completers.InstalledRepoNameCompleter;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.Completion;
import org.apache.karaf.shell.api.action.Option;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.apache.karaf.shell.support.CommandException;
import org.apache.karaf.shell.support.table.Row;
import org.apache.karaf.shell.support.table.ShellTable;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Command(scope = "feature", name = "contains", description = "Finds the features that contain a specified bundle.")
@Service
public class ContainsBundleCommand extends FeaturesCommandSupport {

    @Option(name = "-b", description = "Show features containing the given bundle id", required = false, multiValued = false)
    Long bundleId;

    @Option(name = "-s", description = "Show features containing a bundle with the given symbolic name", required = false, multiValued = false)
    String bundleName;

    @Option(name = "-u", description = "Show features containing a bundle with the given URL", required = false, multiValued = false)
    String bundleUrl;

    @Option(name = "-i", aliases = {"--installed"}, description = "Only list installed features", required = false, multiValued = false)
    boolean onlyInstalled;

    @Option(name = "--repository", description = "Only list features from a repository", required = false, multiValued = false)
    @Completion(InstalledRepoNameCompleter.class)
    String repository;

    @Option(name = "-p", aliases = {"--partial"}, description = "Use partial match on the symbolic name (-s) or the URL (-u)", required = false, multiValued = false)
    boolean partialMatch;

    @Option(name = "--wide", description = "Show wide table format, including feature repository URL and description", required = false, multiValued = false)
    boolean wideFormat;
    @Option(name = "--no-format", description = "Disable table rendered output", required = false, multiValued = false)
    boolean noFormat;

    @Reference
    BundleContext bundleContext;

    @Override
    protected void doExecute(FeaturesService featuresService) throws Exception {
        long count = Stream.of(bundleId, bundleName, bundleUrl).filter(Objects::nonNull).count();
        if (count == 0) {
            throw new CommandException("Either bundle id, name or URL must be specified");
        } else if (count != 1) {
            throw new CommandException("Only one bundle selector (id, name or URL) must be specified");
        }

        // the injected context only sees the bundles of its own region, the system bundle sees all of them
        BundleContext systemContext = bundleContext.getBundle(0).getBundleContext();

        List<String> bundleLocations;
        if (bundleId != null) {
            Bundle bundle = systemContext.getBundle(bundleId);
            if (bundle == null)
                throw new CommandException("No bundles found with id " + bundleId);
            bundleLocations = Stream.of(bundle.getLocation(), bundle.getHeaders().get(Constants.BUNDLE_UPDATELOCATION))
                    .filter(Objects::nonNull)
                    .map(this::stripRegion)
                    .collect(Collectors.toList());
        } else if (bundleName != null) {
            bundleLocations = Arrays.stream(systemContext.getBundles())
                    .filter(this::bySymbolicName)
                    .flatMap(bundle -> Stream.of(bundle.getLocation(), bundle.getHeaders().get(Constants.BUNDLE_UPDATELOCATION)))
                    .filter(Objects::nonNull)
                    .map(this::stripRegion)
                    .collect(Collectors.toList());
            if (bundleLocations.isEmpty())
                throw new CommandException("No bundles found with name " + bundleName);
        } else {
            bundleLocations = List.of(bundleUrl);
        }

        Set<String> filteredBundleLocations = bundleLocations.stream().filter(s -> !s.isBlank()).collect(Collectors.toSet());
        if (filteredBundleLocations.isEmpty())
            throw new CommandException("Could not determine URL of the specified bundle");

        Feature[] features;
        if (repository != null) {
            Repository repo = featuresService.getRepository(repository);
            if (repo == null)
                throw new CommandException("Repository " + repository + " not found");
            features = repo.getFeatures();
        } else
            features = featuresService.listFeatures();

        Set<Feature> containingFeatures = Arrays.stream(features)
                .filter(f -> !onlyInstalled || featuresService.isInstalled(f))
                .filter(f -> Stream.concat(f.getBundles().stream(), f.getConditional().stream().flatMap(c -> c.getBundles().stream()))
                        .anyMatch(byBundleLocation(filteredBundleLocations)))
                .collect(Collectors.toUnmodifiableSet());

        ShellTable table = new ShellTable();
        table.column("Name");
        table.column("Version");
        table.column("Required");
        table.column("State");
        if (wideFormat) {
            table.column("Repository");
            table.column("Description").maxSize(50);
        }
        table.emptyTableText(onlyInstalled ? "No installed features contain the specified bundle" : "No features contain the specified bundle");

        containingFeatures.stream()
                .sorted(Comparator.comparing(Feature::getName).thenComparing(Feature::getVersion))
                .forEach(f -> {
                    Row row = table.addRow();
                    row.addContent(
                            f.getName(),
                            f.getVersion(),
                            featuresService.isRequired(f) ? "x" : "",
                            featuresService.getState(f.getId()));
                    if (wideFormat) {
                        row.addContent(
                                f.getRepositoryUrl(),
                                f.getDescription());
                    }
                });

        table.print(System.out, !noFormat);
    }

    private Predicate<BundleInfo> byBundleLocation(Set<String> bundleLocations) {
        return bundleInfo ->
        {
            String location = bundleInfo.getLocation();
            String originalLocation = bundleInfo.getOriginalLocation();
            // the locations of installed bundles are complete, a partial match would also accept other versions (2.1 and 2.11.0)
            if (partialMatch && bundleUrl != null) {
                return bundleLocations.stream().anyMatch(bundleLocation ->
                        (location != null && location.contains(bundleLocation)) || (originalLocation != null && originalLocation.contains(bundleLocation)));
            } else {
                return bundleLocations.contains(location) || bundleLocations.contains(originalLocation);
            }
        };
    }

    private String stripRegion(String location) {
        int idx = location.lastIndexOf('#');
        return idx > 0 ? location.substring(0, idx) : location;
    }

    private boolean bySymbolicName(Bundle b) {
        if (partialMatch) {
            return b.getSymbolicName() != null && b.getSymbolicName().contains(bundleName);
        } else {
            return bundleName.equals(b.getSymbolicName());
        }
    }

}
