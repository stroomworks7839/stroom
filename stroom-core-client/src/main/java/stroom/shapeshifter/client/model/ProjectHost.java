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

package stroom.shapeshifter.client.model;

import stroom.pipeline.shared.SourceLocation;
import stroom.shapeshifter.client.component.CaptureHues;
import stroom.shapeshifter.config.Instruction.ApplyDirective;
import stroom.shapeshifter.config.Instruction.Read;
import stroom.shapeshifter.config.Project;
import stroom.shapeshifter.config.Template;
import stroom.shapeshifter.shared.ShapeshifterFormats;
import stroom.shapeshifter.shared.ShapeshifterFunctions;
import stroom.shapeshifter.shared.ShapeshifterNote;

import java.util.List;
import java.util.function.Consumer;

/// What every editing presenter in the Design tab sees of the document: the current project, and
/// one way to change it. Edits are replacements (design 43 §4) — the model is immutable records, so
/// an edit is a new [Project] handed back here, and the root keeps the previous one.
public interface ProjectHost {

    Project getProject();

    /// Hand back an edited project; the root re-renders every presenter and re-validates.
    void replace(Project project);


    /// A template's swatch colour: the author's override, or the palette by position (design 18 §5.6).
    String colour(String templateId);

    /// The colour the author chose for a template, or null where it wears the palette's: the choice
    /// itself, which a colour equal to the palette's at its position does not tell (design 59 E9).
    ///
    /// @param templateId the template
    /// @return the chosen colour, or null
    String colourOverride(String templateId);

    /// Choose a template's colour, or null for the palette's; presentation, so the run is never stale for it.
    void setColour(String templateId, String colour);

    // ---- modes (design 18 §5.6) ----

    /// The project's modes, then those declared this session and not yet given to a template. A
    /// mode exists only through its templates and apply sites, so a declared mode is editor state:
    /// offered wherever a mode is picked, listed by the mode editor, gone once a template takes it
    /// or the author forgets it.
    List<String> modes();

    /// Hands on the record formats this Stroom has, which a read may name: asked
    /// of the server once a document, and handed to each asking after.
    ///
    /// @param then Given the formats, now or when they arrive.
    void formats(Consumer<ShapeshifterFormats> then);

    /// Hands on the functions this Stroom has, which a call may name, each said impure or not: asked
    /// of the server once a document, and handed to each asking after (design 51 step 5b).
    ///
    /// @param then Given the functions, now or when they arrive.
    void functions(Consumer<ShapeshifterFunctions> then);

    /// What the compile says the project's parts cost, where the author may not expect it, as the
    /// last validation that compiled gave them (design 51 step 5d): none until one has, and none
    /// while the project does not compile.
    ///
    /// @return The notes.
    default List<ShapeshifterNote> notes() {
        return List.of();
    }

    /// The record formats this Stroom has, where they have already been asked for and told, without
    /// asking: what a read may name, as far as it is known (design 51 M20).
    ///
    /// @return The formats, or null until they are known.
    default ShapeshifterFormats knownFormats() {
        return null;
    }

    /// Opens the workbench on a reader, to try it on a sample pasted for it (design 50 step 4d).
    /// What opened it is left as it was behind the workbench.
    ///
    /// @param reader The read, as its card holds it.
    /// @param dispatch The dispatch of its events, or null where nothing dispatches them yet.
    /// @param binary Whether the reader's format is binary, so its sample is a file chosen.
    void tryRead(Read reader, ApplyDirective dispatch, boolean binary);

    void declareMode(String mode);

    /// Forget a declared mode no template has taken; a mode the project holds is not the editor's to forget.
    void forgetMode(String mode);

    // ---- the run and the trace (design 18 §5; phase B) ----

    /// The sample's text where the editor holds it - a pasted one - or null: a sample read from a
    /// record is the server's to fetch, and the client sees it only as the trace's input.
    String getSample();

    /// The pasted sample the project keeps, whichever kind is in use (design 44 §5s). A stream is
    /// often a temporary look at something else, so choosing one does not throw away what the
    /// author wrote; it is kept, saved and offered back when they return to the pasted kind.
    String getKeptSampleText();

    /// The stream the project keeps, whichever kind is in use; null where it has never had one.
    SourceLocation getKeptSampleLocation();

    /// Where it came from - a record to read, or text pasted - or null for none (design 44 §5).
    SampleSource getSampleSource();

    /// Supply a sample and run.
    void setSampleSource(SampleSource source);

    /// Run the project over the sample now; the trace arrives asynchronously.
    void run();

    /// The last run's trace, or null before the first run.
    TraceModel trace();

    /// Whether the project has changed since the trace was made.
    boolean isStale();

    /// Whether a run is in flight.
    ///
    /// @return whether a run has been asked for and not answered
    boolean isRunning();

    /// Whether the last run failed, so that the trace shown, if any, is an earlier project's
    /// (design 59 E5).
    ///
    /// @return whether the last run failed
    boolean runFailed();

    /// The selected frame — the cursor — as a frame id; [TraceModel#ROOT] for the document.
    long cursor();

    /// The colour of every capture in scope at the cursor, which the input pane draws and the
    /// pattern workbench colours its groups by. A host that keeps one per run and cursor saves
    /// the walk, which at the document over a large sample is the whole tree.
    ///
    /// @return The allocation, or null before the first run.
    default CaptureHues captureHues() {
        final TraceModel trace = trace();
        return trace == null
                ? null
                : CaptureHues.inScope(trace, cursor());
    }

    void setCursor(long frameId);

    // ---- where I was (design 18 §5.3): navigation states, walkable ----

    boolean canGoBack();

    boolean canGoForward();

    void goBack();

    void goForward();

    /// Point at something, or at nothing for null: every surface lights what the request names (design 18 §5.5).
    void hover(Hot hot);

    /// Bring a top-level card of the cursor's body into view (design 18 §5.13.3).
    ///
    /// What clicking the output a card wrote asks for, and **scrolling is the whole of it**.
    /// Pointing at that output already lights the card, and lighting it from here as well would
    /// be undone a moment later, since `highlight` is the pointer's channel. What the click
    /// reaches is a card hover cannot speak for, off the bottom of a long body.
    ///
    /// @param index The card's position in the body.
    void revealCard(int index);

    /// The template with this id in the current project, or null.
    default Template template(final String id) {
        final Project project = getProject();
        if (project == null || id == null) {
            return null;
        }
        for (final Template template : project.templates()) {
            if (id.equals(template.id())) {
                return template;
            }
        }
        return null;
    }

    /// The current project with one template replaced by id.
    default Project withTemplate(final Template template) {
        return Templates.replace(getProject(), template);
    }
}
