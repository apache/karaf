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
package org.apache.karaf.features.internal.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class JacksonUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(JacksonUtil.class);

    private static final ObjectMapper mapper;

    static {
        mapper = new ObjectMapper();
    }

    private JacksonUtil() {
    }

    public static boolean isJson(String uri) {
        try {
            return isJson(new URL(uri).openStream());
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isJson(InputStream inputStream) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            skipByteOrderMark(reader);
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.startsWith("{")) {
                    return true;
                } else {
                    return false;
                }
            }
        }
        return false;
    }

    /**
     * Skip a leading byte order mark, which editors may write at the start of a UTF-8 file:
     * {@link String#trim()} does not remove it, so the first line would not start with '{'.
     */
    private static void skipByteOrderMark(BufferedReader reader) throws IOException {
        reader.mark(1);
        if (reader.read() != '\uFEFF') {
            reader.reset();
        }
    }

    public static Features unmarshal(String uri) throws IOException {
        return unmarshal(uri, new URL(uri).openStream());
    }

    public static Features unmarshal(InputStream inputStream) throws IOException {
        return unmarshal(null, inputStream);
    }

    public static Features unmarshal(String uri, InputStream inputStream) throws IOException {
        Features features = mapper.readValue(inputStream, Features.class);
        features.postUnmarshall(uri);
        return features;
    }

    public static void marshal(Features features, OutputStream outputStream) throws IOException {
        mapper.writeValue(outputStream, features);
    }

    public static void marshal(Features features, Writer writer) throws IOException {
        mapper.writeValue(writer, features);
    }

}
