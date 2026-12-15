package com.ym.ai_story_studio_server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.conversation.ChatRouteGuard;
import com.ym.ai_story_studio_server.conversation.ConversationRouter;
import com.ym.ai_story_studio_server.conversation.ConversationStudio;
import com.ym.ai_story_studio_server.conversation.GuideConversation;
import com.ym.ai_story_studio_server.conversation.GuideStep;
import com.ym.ai_story_studio_server.conversation.MediaNoticeComposer;
import com.ym.ai_story_studio_server.dto.toolbox.chat.ChatSendRequest;
import com.ym.ai_story_studio_server.entity.Job;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.provider.TextGenerationProvider.ChatTurn;
import com.ym.ai_story_studio_server.util.UserContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ToolboxChatServiceTest {
    JdbcTemplate db; AiTextService text; ConversationStudio studio; MediaNoticeComposer notices; GuideConversation guide; ToolboxChatService chat;
    @BeforeEach void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:chat"+System.nanoTime()+";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE toolbox_chat_sessions(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,title VARCHAR(100),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,deleted_at TIMESTAMP)");
        db.execute("CREATE TABLE toolbox_chat_messages(id BIGINT AUTO_INCREMENT PRIMARY KEY,session_id BIGINT,client_request_id VARCHAR(80),role VARCHAR(20),type VARCHAR(10),content CLOB,model VARCHAR(100),job_id BIGINT,status VARCHAR(20),result_url VARCHAR(2048),error_message VARCHAR(1000),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,route_modality VARCHAR(16),route_stage VARCHAR(64),context_summary VARCHAR(500),delivery VARCHAR(20) DEFAULT 'TEXT_JOB',UNIQUE(session_id,client_request_id,role))");
        db.execute("CREATE TABLE jobs(id BIGINT PRIMARY KEY,user_id BIGINT,project_id BIGINT,status VARCHAR(20),meta_json CLOB,error_message VARCHAR(1000),result_url VARCHAR(2048),finished_at TIMESTAMP)");
        text = mock(AiTextService.class);
        studio = mock(ConversationStudio.class);
        notices = mock(MediaNoticeComposer.class);
        guide = mock(GuideConversation.class);
        when(guide.enabled()).thenReturn(false);
        when(studio.accept(anyLong(), anyString(), anyString(), any())).thenReturn(Optional.empty());
        when(studio.view(anyLong())).thenReturn(new ConversationStudio.WorkspaceView("IDLE", null, null, null, "开始"));
        when(notices.compose(anyString(), anyString())).thenAnswer(invocation -> "出图尚未开放。" + invocation.getArgument(1));
        when(notices.summary(anyString(), anyString())).thenAnswer(invocation -> "出图未执行。画面：" + invocation.getArgument(1));
        var jobIds=new java.util.concurrent.atomic.AtomicLong(100);
        when(text.createQueuedConversationJob(anyLong(),anyString(),anyList())).thenAnswer(i -> { Job j=new Job(); j.setId(jobIds.getAndIncrement()); db.update("INSERT INTO jobs(id,user_id,project_id,status,meta_json) VALUES(?,?,0,'PENDING','{}')",j.getId(), i.<Long>getArgument(0)); return j; });
        ConversationRouter router = input -> {
            var decision = ChatRouteGuard.apply(input.message(), input.attachmentNote(), ChatRouteGuard.unparsed());
            return new ConversationRouter.Route(decision.modality(), decision.stage(), decision.needsConfirmation(), null);
        };
        chat = new ToolboxChatService(db, new TransactionTemplate(new DataSourceTransactionManager(ds)), text, new ObjectMapper(), router, studio, notices, guide);
        UserContext.setUserId(1L);
    }
    @AfterEach void cleanup(){UserContext.clear();}
    ChatSendRequest request(String id,String content){return new ChatSendRequest(id,"TEXT","deepseek-flash",content,null);}
    @Test void acceptanceIsIdempotentAndReopeningReturnsBothSavedMessages(){
        long id=chat.createSession(null).id();
        var first=chat.send(id,request("request-1","你好"));
        var retry=chat.send(id,request("request-1","你好"));
        assertThat(retry).isEqualTo(first);
        assertThat(chat.detail(id).messages()).hasSize(2);
        verify(text,times(1)).createQueuedConversationJob(eq(1L),eq("deepseek-flash"),eq(List.of(new ChatTurn("user","你好"))));
    }
    @Test void ownershipAndSerialExecutionAreEnforced(){
        long id=chat.createSession(null).id(); chat.send(id,request("request-1","你好"));
        assertThatThrownBy(()->chat.send(id,request("request-2","下一轮"))).isInstanceOf(BusinessException.class);
        UserContext.setUserId(2L);
        assertThatThrownBy(()->chat.detail(id)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->chat.send(id,request("request-1","你好"))).isInstanceOf(BusinessException.class);
    }
    @Test void successfulServerTurnsAreUsedForNextFrozenContext(){
        long id=chat.createSession(null).id(); chat.send(id,request("request-1","记住苹果"));
        db.update("UPDATE jobs SET status='SUCCEEDED',meta_json='{\"text\":\"记住了\"}' WHERE id=100"); chat.synchronizeResults();
        chat.send(id,request("request-2","记住什么"));
        verify(text).createQueuedConversationJob(eq(1L),eq("deepseek-flash"),eq(List.of(new ChatTurn("user","记住苹果"),new ChatTurn("assistant","记住了"),new ChatTurn("user","记住什么"))));
    }
    @Test void cancelPendingNeverDispatchesAndMediaNeverCallsSupplier(){
        long id=chat.createSession(null).id(); var pair=chat.send(id,request("request-1","你好"));
        assertThat(chat.cancel(pair.assistantMessage().id()).status()).isEqualTo("CANCELED");
        assertThat(db.queryForObject("SELECT status FROM jobs WHERE id=100",String.class)).isEqualTo("CANCELED");
        var drawing = chat.send(id, new ChatSendRequest("request-2","IMAGE","x","画图",null));
        assertThat(drawing.assistantMessage().content()).contains("出图尚未开放");
        assertThat(drawing.assistantMessage().resultUrl()).isNull();
        assertThat(drawing.jobId()).isZero();
        assertThat(db.queryForObject("SELECT route_modality FROM toolbox_chat_messages WHERE id=?", String.class, drawing.assistantMessage().id())).isEqualTo("IMAGE");
        verify(text,times(1)).createQueuedConversationJob(anyLong(),anyString(),anyList());
    }
    @Test void restartFailsUncertainRunningButLeavesPendingRecoverable(){
        long id=chat.createSession(null).id(); chat.send(id,request("request-1","你好"));
        chat.reconcileInterruptedJobs();
        assertThat(chat.pendingJobs()).hasSize(1);
        assertThat(chat.detail(id).messages().get(1).status()).isEqualTo("PENDING");
        db.update("UPDATE jobs SET status='RUNNING'"); chat.reconcileInterruptedJobs();
        assertThat(chat.detail(id).messages().get(1).status()).isEqualTo("FAILED");
        assertThat(chat.detail(id).messages().get(1).errorMessage()).contains("确认");
        verify(text,never()).executeQueuedTextJob(any(),any(),any());
    }
    @Test void failedAcceptanceRollsBackTheJobAndBothMessages(){
        long id=chat.createSession(null).id();
        doAnswer(i->{
            db.update("INSERT INTO jobs(id,user_id,project_id,status,meta_json) VALUES(101,1,0,'PENDING','{}')");
            throw new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.SYSTEM_ERROR);
        }).when(text).createQueuedConversationJob(anyLong(),anyString(),anyList());
        assertThatThrownBy(()->chat.send(id,request("request-1","你好"))).isInstanceOf(BusinessException.class);
        assertThat(chat.detail(id).messages()).isEmpty();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM jobs",Integer.class)).isZero();
    }
    @Test void runningCancellationKeepsSupplierJobAndBlocksAnotherSend(){
        long id=chat.createSession(null).id();var accepted=chat.send(id,request("request-1","你好"));
        db.update("UPDATE jobs SET status='RUNNING'");chat.synchronizeResults();
        chat.cancel(accepted.assistantMessage().id());
        assertThat(db.queryForObject("SELECT status FROM jobs WHERE id=100",String.class)).isEqualTo("RUNNING");
        assertThatThrownBy(()->chat.send(id,request("request-2","第二轮"))).isInstanceOf(BusinessException.class);
        db.update("UPDATE jobs SET status='SUCCEEDED',meta_json='{\"text\":\"供应商结果\"}'");chat.synchronizeResults();
        assertThat(chat.detail(id).messages().get(1).status()).isEqualTo("CANCELED");
    }
    @Test void deletingSessionPreservesTaskAuditAndHidesItFromItsOwner(){
        long id=chat.createSession(null).id();chat.send(id,request("request-1","你好"));chat.deleteSession(id);
        assertThat(chat.sessions()).isEmpty();
        assertThatThrownBy(()->chat.detail(id)).isInstanceOf(BusinessException.class);
        assertThat(chat.pendingJobs()).hasSize(1);
    }
    @Test void overlongContextIsRejectedBeforeAcceptingOrChargingAJob(){
        long id=chat.createSession(null).id();
        for(int i=0;i<100;i++){
            db.update("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status) VALUES(?,?,'USER','TEXT','问题','deepseek-flash','SUCCEEDED')",id,"old"+i);
            db.update("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status) VALUES(?,?,'ASSISTANT','TEXT','答复','deepseek-flash','SUCCEEDED')",id,"old"+i);
        }
        assertThatThrownBy(()->chat.send(id,request("request-new","继续"))).isInstanceOf(BusinessException.class).hasMessageContaining("新对话");
        verifyNoInteractions(text);
    }
    @Test void narrationStaysTextWhileADrawingRequestNeverCallsUpstream(){
        long id = chat.createSession(null).id();
        chat.send(id, request("narration", "帮我写一段旁白"));
        verify(text).createQueuedConversationJob(eq(1L), eq("deepseek-flash"), eq(List.of(new ChatTurn("user", "帮我写一段旁白"))));
        db.update("UPDATE jobs SET status='SUCCEEDED',meta_json='{\"text\":\"旁白正文\"}' WHERE id=100");
        chat.synchronizeResults();
        var photo = chat.send(id, request("photo", "这是一张照片，帮我写一段旁白"));
        assertThat(db.queryForObject("SELECT route_modality FROM toolbox_chat_messages WHERE id=?", String.class, photo.assistantMessage().id())).isEqualTo("TEXT");
        db.update("UPDATE jobs SET status='SUCCEEDED',meta_json='{\"text\":\"看照片写的旁白\"}' WHERE id=101");
        chat.synchronizeResults();
        var drawing = chat.send(id, request("draw", "画一张蓬莱海岸"));
        assertThat(drawing.assistantMessage().status()).isEqualTo("SUCCEEDED");
        assertThat(drawing.assistantMessage().content()).contains("出图尚未开放");
        assertThat(drawing.assistantMessage().resultUrl()).isNull();
        assertThat(db.queryForObject("SELECT result_url FROM toolbox_chat_messages WHERE id=?", String.class, drawing.assistantMessage().id())).isNull();
        chat.send(id, request("next", "继续写"));
        verify(text).createQueuedConversationJob(eq(1L), eq("deepseek-flash"), eq(List.of(
                new ChatTurn("user", "帮我写一段旁白"), new ChatTurn("assistant", "旁白正文"),
                new ChatTurn("user", "这是一张照片，帮我写一段旁白"), new ChatTurn("assistant", "看照片写的旁白"),
                new ChatTurn("user", "画一张蓬莱海岸"), new ChatTurn("assistant", "出图未执行。画面：画一张蓬莱海岸"),
                new ChatTurn("user", "继续写"))));
        verify(text, times(3)).createQueuedConversationJob(anyLong(), anyString(), anyList());
    }
    @Test void studioReplyDoesNotAlsoQueueAChatModelJob(){
        when(studio.accept(anyLong(), anyString(), anyString(), any())).thenReturn(Optional.of(
                new ConversationStudio.Handled("正在整理故事方向", "PENDING", null, "整理方向", "TEXT", "BRAINSTORM")));
        long id = chat.createSession(null).id();
        var accepted = chat.send(id, request("brief", "【创作简报】\n题材：八仙过海"));
        assertThat(accepted.assistantMessage().content()).contains("故事方向");
        assertThat(accepted.assistantMessage().status()).isEqualTo("PENDING");
        verifyNoInteractions(text);
    }
    @Test void changedPayloadCannotReuseAcceptedRequestId(){
        long id=chat.createSession(null).id(); chat.send(id,request("request-1","你好"));
        assertThatThrownBy(()->chat.send(id,request("request-1","更改内容"))).isInstanceOf(BusinessException.class);
    }
    @Test void guidedModeRejectsFreeTextAndAttachments() {
        when(guide.enabled()).thenReturn(true);
        long id = chat.createSession(null).id();
        assertThatThrownBy(() -> chat.send(id, request("free", "帮我写一段旁白"))).hasMessageContaining("演示模式");
        assertThatThrownBy(() -> chat.send(id, request("file", "【文档：a.png】\n画一张"))).hasMessageContaining("演示模式");
        assertThatThrownBy(() -> chat.send(id, request("neg", "不要确认方向 1"))).hasMessageContaining("演示模式");
        verifyNoInteractions(text);
    }
    @Test void cancelingAFinishedStudioTurnDoesNotClearTheCurrentRun() {
        long id = chat.createSession(null).id();
        db.update("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,delivery) VALUES(?,'old','ASSISTANT','TEXT','已完成','deepseek-flash','SUCCEEDED','STUDIO')", id);
        long finished = db.queryForObject("SELECT id FROM toolbox_chat_messages WHERE client_request_id='old'", Long.class);
        chat.cancel(finished);
        verify(studio, never()).onCanceled(anyLong());
        db.update("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,delivery) VALUES(?,'live','ASSISTANT','TEXT','进行中','deepseek-flash','PENDING','STUDIO')", id);
        long live = db.queryForObject("SELECT id FROM toolbox_chat_messages WHERE client_request_id='live'", Long.class);
        chat.cancel(live);
        verify(studio).onCanceled(id);
    }

    @Test void cancelingPendingMediaNotifiesGuideMediaService() {
        long id = chat.createSession(null).id();
        db.update("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,delivery) VALUES(?,'vid','ASSISTANT','VIDEO','生成中','','PENDING','MEDIA_LIVE')", id);
        long mediaId = db.queryForObject("SELECT id FROM toolbox_chat_messages WHERE client_request_id='vid'", Long.class);
        chat.cancel(mediaId);
        verify(guide).cancelMedia(mediaId);
        assertThat(db.queryForObject("SELECT status FROM toolbox_chat_messages WHERE id=?", String.class, mediaId)).isEqualTo("CANCELED");
    }

    @Test void guidedModeTopicAndMediaWorkWithoutTextModelAndRunImageOutsideTransaction() {
        when(guide.enabled()).thenReturn(true);
        when(studio.beginPreparedTopic(anyLong(), eq("eight-immortals"), eq("")))
                .thenReturn(new ConversationStudio.Handled("已选定标题《八仙过海》", "SUCCEEDED", null, "已选定", "TEXT", "BRAINSTORM"));
        when(studio.topicId(anyLong())).thenReturn("eight-immortals");
        when(guide.prepareMedia(anyLong(), eq(GuideStep.parse("guide:image"))))
                .thenReturn(new ConversationStudio.Handled("正在生成画面", "PENDING", null, "生成中", "IMAGE", "IMAGE", "IMAGE", null, "MEDIA_LIVE", null));
        doAnswer(invocation -> {
            long msgId = invocation.getArgument(0);
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', content='现场生成', result_url='/uploads/assets/a.png' WHERE id=?", msgId);
            return null;
        }).when(guide).executeImageTask(anyLong());

        long id = chat.createSession("八仙过海").id();
        var topicRes = chat.send(id, new ChatSendRequest("pick-topic", "TEXT", "", "guide:topic:eight-immortals", null));
        assertThat(topicRes.assistantMessage().status()).isEqualTo("SUCCEEDED");

        var imageRes = chat.send(id, new ChatSendRequest("gen-img", "TEXT", "", "guide:image", null));
        assertThat(imageRes.assistantMessage().status()).isEqualTo("SUCCEEDED");
        assertThat(imageRes.assistantMessage().resultUrl()).isEqualTo("/uploads/assets/a.png");
        verify(guide).enqueueMedia(eq(imageRes.assistantMessage().id()), eq(id), eq("eight-immortals"), eq("image"));
        verify(guide).executeImageTask(imageRes.assistantMessage().id());
        verifyNoInteractions(text);
    }

    @Test void guidedRateLimitRejectsWithoutCreatingRowsOrCallingProvidersAndSkipsReplayAndInvalid() {
        var props = new com.ym.ai_story_studio_server.conversation.GuideRateLimitProperties();
        props.getPerIpHour().setText(1);
        props.getGlobalDay().setText(1);
        var fixedClock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-15T04:00:00Z"), java.time.ZoneId.of("Asia/Shanghai"));
        var limiter = new com.ym.ai_story_studio_server.conversation.GuideRateLimiter(props, fixedClock);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
        var limitedChat = new ToolboxChatService(db, tx, text, new ObjectMapper(),
                input -> new ConversationRouter.Route("TEXT", "CHAT", false, null), studio, notices, guide, limiter);

        when(guide.enabled()).thenReturn(true);
        when(studio.beginPreparedTopic(anyLong(), eq("eight-immortals"), eq("deepseek-flash")))
                .thenReturn(new ConversationStudio.Handled("已整理方向", "SUCCEEDED", null, "完成", "TEXT", "BRAINSTORM"));

        long id = limitedChat.createSession("限流测试").id();

        // Validation failure must NOT consume quota
        assertThatThrownBy(() -> limitedChat.send(id, request("bad-1", "自由提问")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("演示模式");

        // First valid call succeeds (consumes the 1 allowed TEXT quota)
        var first = limitedChat.send(id, request("req-1", "guide:topic:eight-immortals"));
        assertThat(first.assistantMessage().status()).isEqualTo("SUCCEEDED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM toolbox_chat_messages WHERE session_id=?", Integer.class, id)).isEqualTo(2);

        // Idempotent replay with same clientRequestId must NOT consume quota or be rejected
        var replay = limitedChat.send(id, request("req-1", "guide:topic:eight-immortals"));
        assertThat(replay).isEqualTo(first);

        // Second distinct request hits cap -> rejected with no DB rows and no extra studio call
        assertThatThrownBy(() -> limitedChat.send(id, request("req-2", "guide:topic:qi-jiguang")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(com.ym.ai_story_studio_server.common.ResultCode.REQUEST_TOO_FREQUENT.getCode());
                    assertThat(be.getMessage()).contains("名额已用完");
                });
        assertThat(db.queryForObject("SELECT COUNT(*) FROM toolbox_chat_messages WHERE session_id=?", Integer.class, id)).isEqualTo(2);
        verify(studio, times(1)).beginPreparedTopic(anyLong(), anyString(), anyString());
    }
}
