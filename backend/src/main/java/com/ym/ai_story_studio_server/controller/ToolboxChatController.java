package com.ym.ai_story_studio_server.controller;

import com.ym.ai_story_studio_server.common.Result;
import com.ym.ai_story_studio_server.conversation.ConversationStudio;
import com.ym.ai_story_studio_server.conversation.GuideConversation;
import com.ym.ai_story_studio_server.conversation.GuideTopics;
import com.ym.ai_story_studio_server.dto.toolbox.chat.*;
import com.ym.ai_story_studio_server.service.ToolboxChatService;
import com.ym.ai_story_studio_server.util.UserContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/toolbox/chat")
public class ToolboxChatController {
    private final ToolboxChatService chat;
    private final ConversationStudio studio;
    private final GuideConversation guide;
    public ToolboxChatController(ToolboxChatService chat, ConversationStudio studio, GuideConversation guide){this.chat=chat;this.studio=studio;this.guide=guide;}
    public record GuideCatalog(boolean enabled, java.util.List<GuideTopics.Card> topics) {}
    @GetMapping("/guide") public Result<GuideCatalog> guide(){return Result.success(new GuideCatalog(guide.enabled(), guide.topics()));}
    public record CreateSession(@Size(max=100) String title) {}
    @GetMapping("/sessions") public Result<List<ChatSession>> sessions(){return Result.success(chat.sessions());}
    @PostMapping("/sessions") public Result<ChatSession> create(@Valid @RequestBody(required=false) CreateSession request){return Result.success(chat.createSession(request==null?null:request.title()));}
    @GetMapping("/sessions/{id}") public Result<ToolboxChatService.Detail> detail(@PathVariable Long id){return Result.success(chat.detail(id));}
    @PostMapping("/sessions/{id}/messages") public Result<ToolboxChatService.Accepted> send(@PathVariable Long id,@Valid @RequestBody ChatSendRequest request){return Result.success(chat.send(id,request));}
    @PostMapping("/messages/{id}/cancel") public Result<ChatMessage> cancel(@PathVariable Long id){return Result.success(chat.cancel(id));}
    @DeleteMapping("/sessions/{id}") public Result<Void> delete(@PathVariable Long id){chat.deleteSession(id);return Result.success();}
    @GetMapping("/sessions/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id) {
        Long user = UserContext.getUserId();
        byte[] body = studio.export(id, user == null ? 0L : user);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=storyboard-" + id + ".xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }
}
