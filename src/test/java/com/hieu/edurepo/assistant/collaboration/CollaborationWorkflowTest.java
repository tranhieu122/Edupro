package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.dto.AssistantData.*;
import com.hieu.edurepo.assistant.learning.FailureMemoryService;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.LocalOnlyScope;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

/** Real H2 journal, actual workflow threads, fixture specialists; no external AI or production DB. */
class CollaborationWorkflowTest {
    JdbcTemplate jdbc;
    CollaborationStore store;
    UserRepository users;
    AssistantAccessPolicy access;
    AssistantStore evidence;
    DocumentRetrievalService retrieval;
    ConversationService conversations;
    final AtomicInteger retrievalCalls=new AtomicInteger();
    final List<CollaborationSupervisor> services=new ArrayList<>();
    final Chunk chunk=new Chunk("chunk-1","index-1",0,1,"Spring Boot","Spring Boot embeds a web server and runs Java applications independently.");
    @BeforeEach void setup() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V64__agent_9_collaboration.sql")).execute(source);
        jdbc=new JdbcTemplate(source); store=new CollaborationStore(jdbc,new ObjectMapper());
        users=mock(UserRepository.class);access=mock(AssistantAccessPolicy.class);evidence=mock(AssistantStore.class);
        conversations=mock(ConversationService.class);retrieval=mock(DocumentRetrievalService.class);
        for(long id=1;id<=2;id++) {var user=new User();user.setId(id);user.setEnabled(true);user.getRoles().add(new Role(RoleName.USER));when(users.findById(id)).thenReturn(Optional.of(user));}
        when(evidence.index("index-1")).thenReturn(new Index("index-1",10L,20L,"fingerprint","file.pdf","file.pdf",1,"READY",0,null,null,1,false,"READY","local",null,"local-v1","PUBLIC"));
        when(access.document(10)).thenReturn(new DocumentInfo(10,20L,1,"Spring Boot","file.pdf","file.pdf","fingerprint"));
    }
    @AfterEach void close() {services.forEach(CollaborationSupervisor::close);}
    SpecialistAgent specialist(String id,Function<Context,Artifact> action) {
        return new SpecialistAgent() {
            public Descriptor descriptor(){return new Descriptor(id,id,"9.0",Set.of(id),Set.of(),Set.of(),id.equals("maintenance")?Set.of(RoleName.ADMIN):Set.of(),2000,0,0,false,true);}
            public Artifact execute(Context context){context.check();assertTrue(LocalOnlyScope.active());return action.apply(context);}
        };
    }
    CollaborationSupervisor service(Function<Context,Artifact> search,Function<Context,Artifact> verifier) {
        var registry=new CollaborationRegistry(List.of(
                specialist("security",ctx->Artifact.note("allowed")),specialist("memory",ctx->Artifact.note("memory")),
                specialist("retrieval",ctx->{retrievalCalls.incrementAndGet();return search.apply(ctx);}),
                specialist("research",ctx->ctx.input("retrieval")),
                specialist("reasoning",ctx->new Artifact("Spring Boot embeds a web server [1].",ctx.input("retrieval").chunks(),Verdict.NEEDS_REVISION,Map.of("provider","fixture"))),
                specialist("verification",verifier),specialist("learning",ctx->Artifact.note("learned")),
                specialist("recovery",ctx->ctx.input("verification")),
                specialist("direct",ctx->new Artifact("Chào bạn!",List.of(),Verdict.VERIFIED,Map.of())),
                specialist("maintenance",ctx->Artifact.note("resources"))));
        var supervisor=new CollaborationSupervisor(registry,new CollaborationPlanner(),store,users,conversations,retrieval,evidence,access,
                mock(FailureMemoryService.class),mock(ResourceHealthMonitor.class),true,false,5000);
        services.add(supervisor);return supervisor;
    }
    Artifact found(Context ctx){return new Artifact("",List.of(chunk),Verdict.PARTIALLY_VERIFIED,Map.of());}
    Artifact verified(Context ctx){var a=ctx.input("reasoning");return new Artifact(a.text(),a.chunks(),Verdict.PARTIALLY_VERIFIED,a.facts());}
    Snapshot await(CollaborationSupervisor supervisor,String id) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        Snapshot current;
        do {current=supervisor.view(id,1);if(current.state().terminal())return current;Thread.sleep(10);}while(System.nanoTime()<end);
        fail("Workflow did not terminate");return current;
    }
    @Test void workflowExecutesDAGAndWritesDurableSourceReferences() throws Exception {
        var s=service(this::found,this::verified);var created=s.submit(1,"Explain Spring Boot",null,Profile.DEEP,"request-1");
        var done=await(s,created.id());assertEquals(State.COMPLETED,done.state());
        assertEquals("chunk-1",done.outcome().sources().getFirst().chunkId());
        assertEquals(20L,done.outcome().sources().getFirst().versionId());
        assertTrue(store.trace(done.id(),1).stream().anyMatch(r->"PLAN".equals(r.get("event_type"))));
        assertEquals(1,retrievalCalls.get());
        assertEquals(done.outcome(),new CollaborationStore(jdbc,new ObjectMapper()).owned(done.id(),1).outcome());
    }
    @Test void duplicateRequestDoesNotExecuteAgainAndDifferentPayloadConflicts() throws Exception {
        var s=service(this::found,this::verified);var first=s.submit(1,"Spring Boot",null,Profile.STANDARD,"same");await(s,first.id());
        assertEquals(first.id(),s.submit(1,"Spring Boot",null,Profile.STANDARD,"same").id());
        assertEquals(1,retrievalCalls.get());assertThrows(AssistantFailure.class,()->s.submit(1,"Different question",null,Profile.STANDARD,"same"));
    }
    @Test void callerCannotReadOrCancelAnotherOwnersWorkflow() throws Exception {
        var s=service(this::found,this::verified);var first=s.submit(1,"Spring Boot",null,Profile.STANDARD,"owner");await(s,first.id());
        assertThrows(AssistantFailure.class,()->s.view(first.id(),2));assertThrows(AssistantFailure.class,()->s.cancel(first.id(),2));
    }
    @Test void cancellationIsNotOverwrittenByLateTaskCompletion() throws Exception {
        var entered=new CountDownLatch(1);
        var s=service(ctx->{entered.countDown();while(true){ctx.check();try{Thread.sleep(5);}catch(InterruptedException e){Thread.currentThread().interrupt();}}},this::verified);
        var created=s.submit(1,"Spring Boot",null,Profile.STANDARD,"cancel");assertTrue(entered.await(5,TimeUnit.SECONDS));
        assertEquals(State.CANCELLED,s.cancel(created.id(),1).state());Thread.sleep(30);
        assertEquals(State.CANCELLED,s.view(created.id(),1).state());
    }
    @Test void rejectedVerificationNeverLeaksTheDraftAnswer() throws Exception {
        var s=service(this::found,ctx->new Artifact("Insufficient evidence",List.of(),Verdict.REJECTED,Map.of()));
        var done=await(s,s.submit(1,"Spring Boot",null,Profile.STANDARD,"reject").id());
        assertEquals(State.PARTIALLY_COMPLETED,done.state());assertEquals("Insufficient evidence",done.outcome().answer());assertTrue(done.outcome().sources().isEmpty());
    }
    @Test void failedVerifierNeverReturnsUnverifiedModelText() throws Exception {
        var s=service(this::found,ctx->{throw new IllegalStateException("broken validator");});
        var done=await(s,s.submit(1,"Spring Boot",null,Profile.STANDARD,"failed-verifier").id());
        assertFalse(done.outcome().answer().contains("embeds a web server"));assertTrue(done.outcome().sources().isEmpty());
    }
    @Test void staleDocumentEvidenceIsRejectedOnRead() throws Exception {
        var s=service(this::found,this::verified);var done=await(s,s.submit(1,"Spring Boot",null,Profile.STANDARD,"stale").id());
        doThrow(AssistantFailure.missing()).when(access).requireCurrent(any());
        assertThrows(AssistantFailure.class,()->s.view(done.id(),1));
    }
    @Test void userCannotRunPrivilegedMaintenance() {var s=service(this::found,this::verified);assertThrows(AssistantFailure.class,()->s.submit(1,"Maintenance",null,Profile.MAINTENANCE,"maintenance"));}
    @Test void restartMarksOnlyInterruptedReadWorkForExplicitRecovery() throws Exception {
        var actor=new Identity(1,Set.of(RoleName.USER));var pending=store.create(actor,null,Profile.STANDARD,"Spring Boot","restart");
        assertTrue(store.transition(pending,State.QUEUED,null));assertEquals(1,store.recoverInterrupted());
        var s=service(this::found,this::verified);assertEquals(State.RECOVERING,store.owned(pending.id(),1).state());
        s.resume(pending.id(),1);assertEquals(State.COMPLETED,await(s,pending.id()).state());
    }
    @Test void optimisticVersionPreventsConcurrentOverwrite() {
        var current=store.create(new Identity(1,Set.of(RoleName.USER)),null,Profile.FAST,"hi","optimistic");
        assertTrue(store.transition(current,State.QUEUED,null));assertFalse(store.transition(current,State.FAILED,null));
    }
    @Test void greetingSkipsRetrievalAndModel() throws Exception {
        var s=service(this::found,this::verified);var result=await(s,s.submit(1,"xin chào",null,Profile.FAST,"greeting").id());
        assertEquals("Chào bạn!",result.outcome().answer());assertEquals(0,retrievalCalls.get());assertEquals(0,result.outcome().modelCalls());
    }
    @Test void revokedUserIsBlockedBeforeNewWork() {
        var s=service(this::found,this::verified);when(users.findById(1L)).thenReturn(Optional.empty());assertThrows(AssistantFailure.class,()->s.submit(1,"Spring Boot",null,Profile.STANDARD,"revoked"));
    }
    @Test void parallelSubmissionsRespectPerRequestIdempotency() throws Exception {
        var s=service(this::found,this::verified);
        try(var callers=Executors.newFixedThreadPool(2)) {
            var one=callers.submit(()->s.submit(1,"Spring Boot",null,Profile.STANDARD,"concurrent"));
            var two=callers.submit(()->s.submit(1,"Spring Boot",null,Profile.STANDARD,"concurrent"));
            assertEquals(one.get().id(),two.get().id());await(s,one.get().id());assertEquals(1,retrievalCalls.get());
        }
    }
    @Test void ownerCannotFillTheSharedQueue() throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var s=service(ctx->{entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return found(ctx);},this::verified);
        try {
            s.submit(1,"Spring Boot",null,Profile.STANDARD,"owner-one");assertTrue(entered.await(2,TimeUnit.SECONDS));
            s.submit(1,"Spring Boot",null,Profile.STANDARD,"owner-two");
            var failure=assertThrows(AssistantFailure.class,()->s.submit(1,"Spring Boot",null,Profile.STANDARD,"owner-three"));assertEquals(429,failure.status);
        } finally {release.countDown();}
    }
    @Test void queueWaitCountsAgainstWorkflowDeadline() throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var s=service(ctx->{entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return found(ctx);},this::verified);
        var first=s.submit(1,"Spring Boot",null,Profile.STANDARD,"queue-one");assertTrue(entered.await(2,TimeUnit.SECONDS));
        var second=s.submit(1,"Spring Boot",null,Profile.STANDARD,"queue-two");
        jdbc.update("update agent9_workflows set updated_at=? where workflow_id=?",System.currentTimeMillis()-6000,second.id());release.countDown();
        await(s,first.id());assertEquals(State.EXPIRED,await(s,second.id()).state());
    }
    @Test void restartReusesOnlyFreshPolicyCheckedEvidenceFromTheSameWorkflow() throws Exception {
        var pending=store.create(new Identity(1,Set.of(RoleName.USER)),null,Profile.STANDARD,"Spring Boot","checkpoint");
        store.transition(pending,State.QUEUED,null);
        store.event(pending.id(),"retrieval","retrieval","TASK_RESULT","COMPLETED",1,Map.of("evidenceReferences",List.of(new EvidenceReference(chunk.id(),chunk.indexId(),AssistantAccessPolicy.hash(chunk.content())))));
        store.recoverInterrupted();
        when(evidence.query(eq("select * from assistant_chunks where id=?"),eq(AssistantStore.CHUNK),eq(chunk.id()))).thenReturn(List.of(chunk));
        var security=mock(com.hieu.edurepo.assistant.security.agent.SecurityAgentService.class);
        when(security.validateDataChannel(anyString(),any(),anyLong(),anySet(),any(),anyString())).thenReturn(com.hieu.edurepo.assistant.security.agent.SecurityDecision.SecurityEvaluation.allow("OK","OK"));
        var s=service(this::found,this::verified);org.springframework.test.util.ReflectionTestUtils.setField(s,"security",security);
        s.resume(pending.id(),1);assertEquals(State.COMPLETED,await(s,pending.id()).state());assertEquals(0,retrievalCalls.get());
        assertThrows(AssistantFailure.class,()->store.checkpointEvidence(pending.id(),2,"retrieval"));
    }
    @Test void cancellationInterruptsABlockedWorkerInsteadOfWaitingForItsTaskTimeout() throws Exception {
        var entered=new CountDownLatch(1);var interrupted=new CountDownLatch(1);
        var s=service(ctx->{entered.countDown();try{Thread.sleep(8000);}catch(InterruptedException e){interrupted.countDown();Thread.currentThread().interrupt();}ctx.check();return found(ctx);},this::verified);
        var created=s.submit(1,"Spring Boot",null,Profile.STANDARD,"interrupt");assertTrue(entered.await(2,TimeUnit.SECONDS));
        s.cancel(created.id(),1);assertTrue(interrupted.await(1,TimeUnit.SECONDS));assertEquals(State.CANCELLED,s.view(created.id(),1).state());
        Thread.sleep(30);
        verifyNoInteractions((FailureMemoryService)org.springframework.test.util.ReflectionTestUtils.getField(s,"failures"));
    }
}
