package org.example.careeragent.profile;

import java.util.ArrayList;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.example.careeragent.ai.CareerIntelligence;
import org.example.careeragent.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Service;
import static org.example.careeragent.profile.ProfileModels.*;

@Service
public class ProfileService {
    private final ProfileRepository profiles;
    private final CareerIntelligence intelligence;

    public ProfileService(ProfileRepository profiles, CareerIntelligence intelligence) {
        this.profiles = profiles;
        this.intelligence = intelligence;
    }

    public ConversationResult discuss(UUID id, MessageRequest request) {
        var current = requireRevision(id, request.revision());
        var messages = new ArrayList<>(current.messages());
        messages.add(new Message("user", request.text()));
        var proposal = intelligence.discuss(current.profile(), tail(messages));
        messages.add(new Message("assistant", proposal.reply() + "\n" + String.join("\n", proposal.questions())));
        var updated = profiles.update(id, current.revision(),
                proposal.profile().withSearchLocation(current.profile().searchRegion(), current.profile().searchCity()),
                tail(messages), false);
        return new ConversationResult(updated, proposal.reply(), proposal.questions());
    }

    public ProfileState edit(UUID id, UpdateRequest request) {
        var current = requireRevision(id, request.revision());
        // Manual corrections supersede old conversation; keep the current profile as the source of truth.
        var updated = request.profile();
        if (updated.searchRegion() == null) {
            updated = updated.withSearchLocation(current.profile().searchRegion(), current.profile().searchCity());
        }
        return profiles.update(id, current.revision(), updated, List.of(), false);
    }

    public ProfileState selectSearchRegion(UUID id, SearchRegion region) {
        var current = profiles.get(id);
        if (region == current.profile().searchRegion()) return current;
        return profiles.update(id, current.revision(), current.profile().withSearchRegion(region),
                current.messages(), current.confirmed());
    }

    public ProfileState selectSearchCity(UUID id, String input) {
        var current = profiles.get(id);
        String city = input.strip();
        if (!city.equals("-") && !city.matches("[\\p{L}][\\p{L} .’'\\-]{0,99}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Укажи название города, например /city Казань.");
        }
        var updated = current.profile().withSearchLocation(city.equals("-")
                ? current.profile().searchRegion() : SearchRegion.RUSSIA, city.equals("-") ? null : city);
        if (updated.equals(current.profile())) return current;
        return profiles.update(id, current.revision(), updated, current.messages(), current.confirmed());
    }

    public ConversationResult importResume(UUID id, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 10_000_000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Загрузите PDF размером до 10 МБ.");
        }
        try {
            return importResume(id, file.getBytes());
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Не удалось прочитать PDF.");
        }
    }

    public ConversationResult importResume(UUID id, byte[] bytes) {
        var current = profiles.get(id);
        if (bytes.length > 10_000_000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Загрузите PDF размером до 10 МБ.");
        }
        try {
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F' || bytes[4] != '-') {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Файл не похож на PDF.");
            }
            String text;
            try (var document = Loader.loadPDF(bytes)) {
                text = new PDFTextStripper().getText(document).strip();
            }
            if (text.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "В PDF не найден текст. Возможно, это скан без OCR.");
            if (text.length() > 30_000) text = text.substring(0, 30_000);
            var proposal = intelligence.fromResume(text);
            var messages = List.of(new Message("assistant", proposal.reply() + "\n" + String.join("\n", proposal.questions())));
            var importedProfile = new ProfileData(proposal.profile().goal(), proposal.profile().experience(),
                    proposal.profile().skills(), List.of(), List.of(), current.profile().searchRegion(),
                    current.profile().searchCity());
            var updated = profiles.update(id, current.revision(), importedProfile, messages, false);
            return new ConversationResult(updated, proposal.reply(), proposal.questions());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Не удалось прочитать PDF. Проверьте, что файл не повреждён и не защищён паролем.");
        }
    }

    public ProfileState confirm(UUID id, RevisionRequest request) {
        var current = requireRevision(id, request.revision());
        if (current.profile().goal().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Сначала укажите карьерную цель.");
        }
        if (current.confirmed()) {
            return current;
        }
        return profiles.update(id, current.revision(), current.profile(), current.messages(), true);
    }

    private ProfileState requireRevision(UUID id, long revision) {
        var current = profiles.get(id);
        if (current.revision() != revision) {
            throw new ApiException(HttpStatus.CONFLICT, "Профиль изменился. Используйте его актуальную revision.");
        }
        return current;
    }

    private List<Message> tail(List<Message> messages) {
        var result = new ArrayList<Message>();
        int characters = 0;
        for (int i = messages.size() - 1; i >= 0 && result.size() < 12; i--) {
            if (characters + messages.get(i).text().length() > 30000) break;
            result.addFirst(messages.get(i));
            characters += messages.get(i).text().length();
        }
        return List.copyOf(result);
    }
}
