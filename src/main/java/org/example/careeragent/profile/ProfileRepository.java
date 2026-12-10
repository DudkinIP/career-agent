package org.example.careeragent.profile;

import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.example.careeragent.api.ApiException;
import org.example.careeragent.persistence.JsonCodec;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import static org.example.careeragent.profile.ProfileModels.*;

@Repository
public class ProfileRepository {
    private final JdbcTemplate jdbc;
    private final JsonCodec json;

    public ProfileRepository(JdbcTemplate jdbc, JsonCodec json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public ProfileState create() {
        var id = UUID.randomUUID();
        var now = Instant.now().toString();
        jdbc.update("""
                INSERT INTO search_profile(id, revision, confirmed, data_json, messages_json, created_at, updated_at)
                VALUES (?, 0, false, ?, '[]', ?, ?)
                """, id.toString(), json.write(ProfileData.empty()), now, now);
        return get(id);
    }

    public ProfileState get(UUID id) {
        return jdbc.query("SELECT * FROM search_profile WHERE id = ?", mapper(), id.toString())
                .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Профиль не найден."));
    }

    public ProfileState update(UUID id, long revision, ProfileData data, List<Message> messages, boolean confirmed) {
        int changed = jdbc.update("""
                UPDATE search_profile SET revision = revision + 1, confirmed = ?, data_json = ?,
                  messages_json = ?, updated_at = ? WHERE id = ? AND revision = ?
                """, confirmed, json.write(data), json.write(messages), Instant.now().toString(), id.toString(), revision);
        if (changed != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "Профиль изменился. Прочитайте актуальную версию и повторите действие.");
        }
        return get(id);
    }

    private RowMapper<ProfileState> mapper() {
        return (rs, row) -> new ProfileState(UUID.fromString(rs.getString("id")), rs.getLong("revision"),
                rs.getBoolean("confirmed"), json.read(rs.getString("data_json"), ProfileData.class),
                json.read(rs.getString("messages_json"), new TypeReference<List<Message>>() {}),
                Instant.parse(rs.getString("created_at")), Instant.parse(rs.getString("updated_at")));
    }
}
