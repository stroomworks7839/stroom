/*
 * Copyright 2026 Crown Copyright
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package stroom.shapeshifter.pipeline;

import stroom.shapeshifter.config.ConfigException;
import stroom.shapeshifter.config.Route;
import stroom.shapeshifter.engine.ProjectReader;
import stroom.shapeshifter.engine.Shapeshifter;
import stroom.shapeshifter.engine.format.RecordFormat;
import stroom.shapeshifter.engine.format.RecordReader;
import stroom.shapeshifter.engine.format.Records;
import stroom.shapeshifter.engine.function.FunctionRegistry;
import stroom.shapeshifter.engine.value.StreamSource;
import stroom.shapeshifter.format.json.JsonFormat;
import stroom.shapeshifter.format.json.JsonFormatModule;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Module;
import com.google.inject.multibindings.Multibinder;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The formats under Stroom's Guice (design 50 S7): each a module's binding, collected into the
/// one registry every configuration compiles against, so that a format is added by installing
/// its module, with nothing in the pipeline naming it.
class TestStroomFormats {

    /// The document reading `people[*]` of a json input into one record template.
    private static final String PEOPLE = """
            {"name": "people", "version": 5,
             "source": {"buffer_size": 2000, "ignore_errors": false, "encoding": "utf-8"},
             "templates": [
              {"id": "00000000-0000-0000-0000-000000000001", "name": "root", "match": "source",
               "body": [{"apply-templates": {"select": {"parts": [{"capture": {"group": 0}}]},
                 "read": {"format": "json", "route": "people[*]"}, "mode": "people"}}]},
              {"id": "00000000-0000-0000-0000-000000000002", "name": "person", "mode": "people",
               "match": "record"}
             ]}
            """;

    /// What [ShapeshifterModule] declares, alone: the set, which no format has filled.
    private static final Module DECLARED = binder -> Multibinder.newSetBinder(binder, RecordFormat.class);

    @Test
    void theFormatsStroomInstallsAreEachInTheRegistry() {
        assertThat(InstalledFormats.REGISTRY.names()).containsExactly("json", "parquet", "xml");
        assertThat(InstalledFormats.REGISTRY.format("json")).isInstanceOf(JsonFormat.class);
    }

    @Test
    void aStroomThatInstallsNoFormatHasNoneAndRefusesAReadOfOne() {
        final StroomFormats none = Guice.createInjector(DECLARED).getInstance(StroomFormats.class);

        assertThat(none.registry().names()).isEmpty();
        assertThatThrownBy(() -> compile(none))
                .isInstanceOf(ConfigException.class)
                .hasMessage("Template 'root' reads 'json' on an apply-templates, and no json reader is registered with"
                            + " this compile");
    }

    @Test
    void aFormatBoundByAModuleOfItsOwnReachesACompile() {
        final List<Route> routes = new ArrayList<>();
        final StroomFormats formats = Guice.createInjector(DECLARED, new AbstractModule() {
            @Override
            protected void configure() {
                Multibinder.newSetBinder(binder(), RecordFormat.class).addBinding()
                        .toInstance(new Recording(routes));
            }
        }).getInstance(StroomFormats.class);

        compile(formats);

        assertThat(formats.registry().names()).containsExactly("json");
        assertThat(routes).containsExactly(Route.parse("people[*]"));
    }

    @Test
    void aFormatsModuleInstalledTwiceIsOneFormat() {
        final StroomFormats twice = Guice.createInjector(DECLARED, new JsonFormatModule(), new JsonFormatModule())
                .getInstance(StroomFormats.class);

        assertThat(twice.registry().names()).containsExactly("json");
    }

    @Test
    void theFormatsAreCollectedOnce() {
        final StroomFormats formats = Guice.createInjector(DECLARED, new JsonFormatModule())
                .getInstance(StroomFormats.class);

        assertThat(formats.registry()).isSameAs(formats.registry());
    }

    private static void compile(final StroomFormats formats) {
        Shapeshifter.compile(ProjectReader.read(PEOPLE), FunctionRegistry.EMPTY, formats.registry());
    }

    /// A json format of a test's own, which says the route of each template it makes a reader for.
    private static final class Recording implements RecordFormat {

        private final List<Route> routes;

        private Recording(final List<Route> routes) {
            this.routes = routes;
        }

        @Override
        public String name() {
            return "json";
        }

        @Override
        public StreamSource.Access access() {
            return StreamSource.Access.FORWARD;
        }

        @Override
        public boolean takesRoute() {
            return true;
        }

        @Override
        public RecordReader reader(final Route route,
                                   final Map<String, String> options,
                                   final List<String> fields,
                                   final boolean image) {
            routes.add(route);
            return stream -> Records.unreadable("a test's format reads nothing");
        }
    }
}
