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

/// Where an event came from in its input: the matches open as a run goes ([InputLocations]),
/// the lines and columns of its offsets ([LineIndex], counted by [LineCounts] as the bytes pass
/// its taps, [LineTaps]), and the two SAX locators, one asked as the reader's events are made
/// ([AskedLocator]) and one told as the filter's are delivered ([LiveLocator]).

package stroom.shapeshifter.pipeline.locate;
