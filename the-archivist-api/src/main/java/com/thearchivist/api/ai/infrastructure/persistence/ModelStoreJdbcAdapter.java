package com.thearchivist.api.ai.infrastructure.persistence;

import com.thearchivist.api.ai.domain.models.AiModel;
import com.thearchivist.api.ai.domain.ports.out.ModelStorePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Modelos en la tabla {@code ai_models}, como JSON comprimido (unos 60 KB cada uno). */
@Component
public class ModelStoreJdbcAdapter implements ModelStorePort {

    private static final Logger log = LoggerFactory.getLogger(ModelStoreJdbcAdapter.class);
    private static final String BUNDLED = "ai/base-model.json.gz";
    /** Se conservan los últimos modelos por si hay que volver atrás. */
    private static final int KEEP = 8;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ModelStoreJdbcAdapter(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<AiModel> active() {
        return jdbc.sql("""
                        SELECT payload FROM the_archivist.ai_models
                        WHERE status = 'ACTIVE' AND schema_version = :schema
                        ORDER BY trained_at DESC LIMIT 1
                        """)
                .param("schema", AiModel.SCHEMA)
                .query((rs, i) -> rs.getBytes("payload")).optional()
                .flatMap(bytes -> read(new ByteArrayInputStream(bytes), "guardado"));
    }

    @Override
    public Optional<AiModel> bundled() {
        ClassPathResource resource = new ClassPathResource(BUNDLED);
        if (!resource.exists()) return Optional.empty();
        try (InputStream in = resource.getInputStream()) {
            return read(in, "de fábrica").filter(m -> m.schema() == AiModel.SCHEMA);
        } catch (IOException e) {
            log.warn("No se pudo leer el modelo de fábrica: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    @Transactional
    public void activate(AiModel model) {
        jdbc.sql("UPDATE the_archivist.ai_models SET status = 'ARCHIVED' WHERE status = 'ACTIVE'").update();
        insert(model, "ACTIVE", null, write(model));
        jdbc.sql("""
                DELETE FROM the_archivist.ai_models WHERE id NOT IN (
                    SELECT id FROM the_archivist.ai_models ORDER BY status = 'ACTIVE' DESC, trained_at DESC LIMIT :keep)
                """).param("keep", KEEP).update();
    }

    @Override
    @Transactional
    public void reject(AiModel model, String reason) {
        insert(model, "REJECTED", reason, null);
    }

    private void insert(AiModel model, String status, String note, byte[] payload) {
        jdbc.sql("""
                        INSERT INTO the_archivist.ai_models (schema_version, status, trained_at, matches, evaluation, note, payload)
                        VALUES (:schema, :status, :at, :matches, CAST(:evaluation AS jsonb), :note, :payload)
                        """)
                .param("schema", model.schema())
                .param("status", status)
                .param("at", Timestamp.from(model.trainedAt()))
                .param("matches", model.data().matches())
                .param("evaluation", json.writeValueAsString(model.evaluation()))
                .param("note", note, java.sql.Types.VARCHAR)
                .param("payload", payload, java.sql.Types.BINARY)
                .update();
    }

    private Optional<AiModel> read(InputStream gz, String which) {
        try (InputStream in = new GZIPInputStream(gz)) {
            return Optional.of(json.readValue(in, AiModel.class));
        } catch (IOException | RuntimeException e) {
            log.warn("No se pudo leer el modelo {}: {}", which, e.getMessage());
            return Optional.empty();
        }
    }

    private byte[] write(AiModel model) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(json.writeValueAsBytes(model));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
