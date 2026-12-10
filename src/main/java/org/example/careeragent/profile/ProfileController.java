package org.example.careeragent.profile;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;
import static org.example.careeragent.profile.ProfileModels.*;

@RestController
@RequestMapping("/api/profiles")
public class ProfileController {
    private final ProfileRepository profiles;
    private final ProfileService service;

    public ProfileController(ProfileRepository profiles, ProfileService service) {
        this.profiles = profiles;
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProfileState create() { return profiles.create(); }

    @GetMapping("/{id}")
    public ProfileState get(@PathVariable UUID id) { return profiles.get(id); }

    @PostMapping("/{id}/messages")
    public ConversationResult discuss(@PathVariable UUID id, @Valid @RequestBody MessageRequest request) {
        return service.discuss(id, request);
    }

    @PostMapping(value = "/{id}/resume", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ConversationResult importResume(@PathVariable UUID id, @RequestPart("file") MultipartFile file) {
        return service.importResume(id, file);
    }

    @PutMapping("/{id}")
    public ProfileState edit(@PathVariable UUID id, @Valid @RequestBody UpdateRequest request) {
        return service.edit(id, request);
    }

    @PostMapping("/{id}/confirm")
    public ProfileState confirm(@PathVariable UUID id, @Valid @RequestBody RevisionRequest request) {
        return service.confirm(id, request);
    }
}
