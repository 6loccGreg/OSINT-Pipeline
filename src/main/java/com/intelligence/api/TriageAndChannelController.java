package com.intelligence.api;

import com.intelligence.api.ApiDtos.PageResponse;
import com.intelligence.api.TriageAndChannelService.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
public class TriageAndChannelController {
    private final TriageAndChannelService service;

    public TriageAndChannelController(TriageAndChannelService service) {
        this.service = service;
    }

    @GetMapping("/unresolved-mentions")
    public PageResponse<UnresolvedMentionItem> listUnresolvedMentions(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String mentionKind,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return service.listUnresolvedMentions(status, mentionKind, limit, offset);
    }

    @PostMapping("/unresolved-mentions/{id}/resolve")
    public UnresolvedMentionItem resolveMention(
            @PathVariable Long id,
            @RequestBody ResolveMentionRequest request
    ) {
        return service.resolveMention(id, request);
    }

    @PostMapping("/unresolved-mentions/{id}/reject")
    public UnresolvedMentionItem rejectMention(@PathVariable Long id) {
        return service.rejectMention(id);
    }

    @PostMapping("/entities/{id}/merge")
    public MergeEntityResponse mergeEntity(
            @PathVariable Long id,
            @RequestBody MergeEntityRequest request
    ) {
        return service.mergeEntity(id, request);
    }

    @GetMapping("/channels")
    public List<ChannelItem> listChannels() {
        return service.listChannels();
    }

    @PostMapping("/channels")
    @ResponseStatus(HttpStatus.CREATED)
    public ChannelItem createChannel(@RequestBody CreateChannelRequest request) {
        return service.createChannel(request);
    }

    @PatchMapping("/channels/{id}")
    public ChannelItem updateChannel(
            @PathVariable Long id,
            @RequestBody UpdateChannelRequest request
    ) {
        return service.updateChannel(id, request);
    }
}
