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



package stroom.shapeshifter.format.parquet;

import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.conf.PlainParquetConfiguration;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.InputFile;

import java.io.IOException;

/// What parquet-java reads as a file (design 42 §9d, design 50 S4): a region of bytes held
/// ([ParquetBuffer]), or a stream it seeks in ([ParquetStream]). No Hadoop `FileSystem` is
/// involved in either.
abstract class ParquetInput implements InputFile {

    /// The file opened for reading, its footer read. Its options are parquet-java's plain
    /// configuration, not Hadoop's: Hadoop's `Configuration` loads its defaults from XML through
    /// Woodstox, which `stroom-hadoop`'s non-transitive classpath does not carry and a file the
    /// engine hands over has no use for. Its pages are decompressed by [ParquetCodecs], for the
    /// same reason.
    ///
    /// @return The reader, which the caller closes.
    /// @throws IOException where the file is no Parquet file, or its footer cannot be read.
    ParquetFileReader open() throws IOException {
        return ParquetFileReader.open(this, ParquetReadOptions.builder(new PlainParquetConfiguration())
                .withCodecFactory(ParquetCodecs.CODECS)
                .build());
    }

    // What parquet-java calls the file in what it says of it
    @Override
    public String toString() {
        return "the content";
    }
}
