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

/**
 * Parquet as a native format, over parquet-java (design 42 §9d).
 *
 * <p>{@link stroom.shapeshifter.formats.parquet.ParquetFormat} is the one class anything outside
 * can name; the reader, its reading of a file held in memory, and the codecs it decompresses with
 * are the package's own (ruling 3), and implement the engine's seam and nothing else.
 */
package stroom.shapeshifter.formats.parquet;
