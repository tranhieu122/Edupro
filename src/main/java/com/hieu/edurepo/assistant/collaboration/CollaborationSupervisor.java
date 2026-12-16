package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.dto.AssistantData.*;
import com.hieu.edurepo.assistant.learning.FailureMemoryService;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.LocalOnlyScope;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.security.ModelText;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.IncidentSignal;
import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

@Service
public class CollaborationSupervisor {
    @org.springframework.beans.factory.annotation.Autowired
    private com.hieu.edurepo.assistant.security.agent.SecurityAgentService security;
    private final CollaborationRegistry registry;
    private final CollaborationPlanner planner;
    private final CollaborationStore store;
    private final UserRepository users;
    private final ConversationService conversations;
    private final DocumentRetrievalService retrieval;
    private final AssistantStore evidenceStore;
    private final AssistantAccessPolicy access;
    private final FailureMemoryService failures;
    private final ResourceHealthMonitor resources;
    private final boolean enabled, chatEnabled;
    private final long timeoutMs;
    private final ThreadPoolExecutor workflows = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("agent9-workflow-",0).factory(), new ThreadPoolExecutor.AbortPolicy());
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), Thread.ofPlatform().daemon().name("agent9-task-",0).factory(), new ThreadPoolExecutor.AbortPolicy());
    private final ConcurrentMap<String,AtomicBoolean> running = new ConcurrentHashMap<>();
    private final ConcurrentMap<String,Long> runningOwners = new ConcurrentHashMap<>();
    private final ConcurrentMap<String,FutureTask<Void>> workflowJobs = new ConcurrentHashMap<>();
    private final ConcurrentMap<String,Long> circuitUntil = new ConcurrentHashMap<>();
    private final ConcurrentMap<String,AtomicInteger> failureCounts = new ConcurrentHashMap<>();

    public CollaborationSupervisor(CollaborationRegistry registry, CollaborationPlanner planner, CollaborationStore store,
            UserRepository users, ConversationService conversations, DocumentRetrievalService retrieval, AssistantStore evidenceStore,
            AssistantAccessPolicy access, FailureMemoryService failures, ResourceHealthMonitor resources,
            @Value("${app.assistant.collaboration.enabled:false}") boolean enabled,
            @Value("${app.assistant.collaboration.chat-enabled:false}") boolean chatEnabled,
            @Value("${app.assistant.collaboration.timeout-ms:90000}") long timeoutMs) {
        this.registry=registry; this.planner=planner; this.store=store; this.users=users; this.conversations=conversations;
        this.retrieval=retrieval; this.evidenceStore=evidenceStore; this.access=access; this.failures=failures;
        this.resources=resources; this.enabled=enabled; this.chatEnabled=chatEnabled;
        this.timeoutMs=Math.max(1000, Math.min(120000, timeoutMs));
    }
    public boolean enabled() { return enabled; }
    public Identity identity(long owner) {
        var user=users.findById(owner).orElseThrow(AssistantFailure::missing);
        if (!user.isEnabled()) throw new AssistantFailure(403,"ACCOUNT_DISABLED","Tài khoản không hoạt động.");
        return new Identity(owner, user.getRoles().stream().map(com.hieu.edurepo.entity.Role::getName).collect(java.util.stream.Collectors.toSet()));
    }
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        if (!enabled) return;
        store.recoverInterrupted();
        for (var config : store.settings()) registry.setEnabled(config.get("agent_id").toString(), Boolean.TRUE.equals(config.get("enabled")));
    }
    public Snapshot submit(long owner, String question, String session, Profile profile, String requestKey) {
        requireEnabled(); Identity actor=identity(owner);
        if (question==null || question.isBlank() || question.length()>2000 || requestKey==null || requestKey.isBlank() || requestKey.length()>100)
            throw new AssistantFailure(400,"INVALID_WORKFLOW_INPUT","Câu hỏi hoặc mã yêu cầu không hợp lệ.");
        if (session!=null) conversations.validateGlobalSession(owner, session);
        if (profile==null) profile=Profile.STANDARD;
        if (profile==Profile.MAINTENANCE && (!actor.roles().contains(RoleName.ADMIN) || !resources.isHeavyMaintenanceAllowed() || !running.isEmpty()))
            throw new AssistantFailure(429,"MAINTENANCE_DEFERRED","Bảo trì cần quyền Admin và tài nguyên nhàn rỗi.");
        var snapshot=store.create(actor, session, profile, ModelText.redact(question.strip()), requestKey);
        if (snapshot.state()==State.CREATED) schedule(snapshot);
        return store.owned(snapshot.id(),owner);
    }
    private void schedule(Snapshot snapshot) {
        var cancelled=new AtomicBoolean();
        synchronized(running) {
            if(running.containsKey(snapshot.id())) return;
            if(runningOwners.values().stream().filter(owner->owner==snapshot.ownerId()).count()>=2) {
                store.transition(snapshot,State.FAILED,null);
                throw new AssistantFailure(429,"OWNER_WORKFLOW_LIMIT","Mỗi người dùng chỉ có tối đa hai workflow đang hoạt động.");
            }
            running.put(snapshot.id(),cancelled); runningOwners.put(snapshot.id(),snapshot.ownerId());
        }
        if (!store.transition(snapshot,State.QUEUED,null)) {running.remove(snapshot.id());runningOwners.remove(snapshot.id()); return;}
        SecurityContext captured=SecurityContextHolder.createEmptyContext();
        captured.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        var job=new FutureTask<Void>(() -> {
            try {execute(snapshot.id(),snapshot.ownerId(),cancelled,captured);}
            finally {running.remove(snapshot.id());runningOwners.remove(snapshot.id());workflowJobs.remove(snapshot.id());}
            return null;
        });
        workflowJobs.put(snapshot.id(),job);
        try { workflows.execute(job); }
        catch (RejectedExecutionException full) {
            workflowJobs.remove(snapshot.id());running.remove(snapshot.id());runningOwners.remove(snapshot.id()); finish(snapshot.id(),snapshot.ownerId(),State.FAILED,null);
            throw new AssistantFailure(429,"WORKFLOW_QUEUE_FULL","Hàng đợi workflow đã đầy.");
        }
    }
    public Snapshot view(String id,long owner) {
        identity(owner); var snapshot=store.owned(id,owner);
        if (snapshot.outcome()!=null) validateSources(snapshot.outcome().sources());
        return snapshot;
    }
    public Snapshot cancel(String id,long owner) {
        identity(owner); var snapshot=store.owned(id,owner);
        var flag=running.get(id); if(flag!=null) flag.set(true);
        if (!snapshot.state().terminal() && store.transition(snapshot,State.CANCELLED,
                new Outcome(id,State.CANCELLED,"Đã hủy workflow.",Verdict.REJECTED,List.of(),List.of(),List.of(),"none",0,0)))
            store.event(id,null,"supervisor","TASK_CANCELLED",State.CANCELLED.name(),0,Map.of());
        var job=workflowJobs.get(id);
        if(job!=null) {
            job.cancel(true);
            if(workflows.remove(job)) {workflowJobs.remove(id);running.remove(id);runningOwners.remove(id);}
        }
        return store.owned(id,owner);
    }
    public Snapshot resume(String id,long owner) {
        requireEnabled(); identity(owner); var snapshot=store.owned(id,owner);
        if (snapshot.state()!=State.RECOVERING) throw new AssistantFailure(409,"NOT_RECOVERABLE","Workflow không chờ phục hồi.");
        // Only read-only plans are allowed; no write operation can be replayed after restart.
        if (snapshot.sessionId()!=null) conversations.validateGlobalSession(owner,snapshot.sessionId());
        schedule(snapshot); return store.owned(id,owner);
    }
    private void execute(String id,long owner,AtomicBoolean cancelled,SecurityContext securityContext) {
        long started=System.nanoTime(); var steps=new ArrayList<Step>(); ExecutionBudget budget=null;
        try {
            Snapshot snapshot=store.owned(id,owner); if(snapshot.state().terminal()) return;
            long remainingTime=timeoutMs-(System.currentTimeMillis()-snapshot.updatedAt());
            if(remainingTime<=0) throw new AssistantFailure(504,"WORKFLOW_TIMEOUT","Workflow hết thời gian trong hàng đợi.");
            if(!store.transition(snapshot,State.PLANNING,null)) return;
            snapshot=store.owned(id,owner);
            var actor=identity(owner);
            if(snapshot.sessionId()!=null) conversations.validateGlobalSession(owner,snapshot.sessionId());
            var plan=planner.plan(snapshot.question(),snapshot.profile());
            var ordered=planner.validateAndOrder(plan,registry,actor);
            store.event(id,null,"supervisor","PLAN",State.PLANNING.name(),0,Map.of("profile",plan.profile(),"nodes",ordered));
            budget=new ExecutionBudget(remainingTime,plan.maxModelCalls(),3000);
            var board=new WorkflowBlackboard(owner,id,ordered.stream().collect(java.util.stream.Collectors.toMap(Task::id,Task::agentId)));
            if(!store.transition(snapshot,State.RUNNING,null)) return;
            var remaining=new LinkedHashMap<String,Task>(); ordered.forEach(t->remaining.put(t.id(),t));
            Set<String> completed=new HashSet<>();
            while(!remaining.isEmpty()) {
                budget.check(cancelled::get);
                var ready=remaining.values().stream().filter(t->completed.containsAll(t.dependencies())).limit(2).toList();
                if(ready.isEmpty()) throw new IllegalStateException("No ready tasks");
                var futures=new LinkedHashMap<Task,Future<Artifact>>();
                var startTimes=new HashMap<String,Long>();
                for(Task task:ready) {
                    if(task.agentId().equals("verification")) {
                        var current=store.owned(id,owner);
                        if(current.state().terminal()) return;
                        if(!store.transition(current,State.VERIFYING,null)) return;
                    }
                    Identity current=identity(owner); registry.require(task.agentId(),current);
                    var ctx=new Context(id,current,snapshot.question(),snapshot.sessionId(),board.snapshot(actor),budget,cancelled::get);
                    startTimes.put(task.id(),System.nanoTime());
                    futures.put(task,workers.submit(() -> runTask(task,ctx,securityContext)));
                }
                try {
                    for(var entry:futures.entrySet()) {
                        Task task=entry.getKey(); Artifact artifact; String code="OK"; State state=State.COMPLETED;
                        try {
                            long limit=Math.min(budget.remainingMillis(),registry.require(task.agentId(),identity(owner)).descriptor().timeoutMs());
                            artifact=entry.getValue().get(Math.max(1,limit),TimeUnit.MILLISECONDS);
                        } catch(Exception failure) {
                            entry.getValue().cancel(true);
                            if(failure instanceof InterruptedException) {
                                Thread.currentThread().interrupt();
                                throw new AssistantFailure(499,"CANCELLED","Đã dừng workflow.");
                            }
                            Throwable cause=failure instanceof ExecutionException ? failure.getCause() : failure;
                            code=cause instanceof AssistantFailure af ? af.code : failure instanceof TimeoutException ? "AGENT_TIMEOUT" : "AGENT_FAILURE";
                            if(cause instanceof AssistantFailure af && (af.status==403 || af.status==499)) throw af;
                            state=State.FAILED; artifact=Artifact.note("Task unavailable: "+code);
                            reportFailure(task,id,identity(owner),code);
                            if(task.agentId().equals("security")) throw new AssistantFailure(403,"SECURITY_CHECK_UNAVAILABLE","Không thể xác minh an toàn yêu cầu.");
                        }
                        long elapsed=(System.nanoTime()-startTimes.get(task.id()))/1_000_000;
                        var msg=new CollaborationModels.Message(UUID.randomUUID().toString(),id,id,task.id(),task.agentId(),"supervisor",MessageType.TASK_RESULT,
                                owner,snapshot.sessionId(),"1",Instant.now().plusSeconds(120),Map.of("status",state.name(),"code",code));
                        board.receive(msg,artifact,actor);
                        store.event(id,task.id(),task.agentId(),"TASK_RESULT",state.name(),elapsed,
                                Map.of("code",code,"verdict",artifact.verdict().name(),"evidence",artifact.chunks().stream().map(Chunk::id).toList(),"messageId",msg.messageId(),
                                        "evidenceReferences",artifact.chunks().stream().map(c->new EvidenceReference(c.id(),c.indexId(),AssistantAccessPolicy.hash(c.content()))).toList()));
                        steps.add(new Step(task.id(),task.agentId(),state,elapsed,Integer.parseInt(artifact.facts().getOrDefault("attempts","1")),code));
                        completed.add(task.id());remaining.remove(task.id());
                    }
                } finally { futures.values().forEach(f -> {if(!f.isDone()) f.cancel(true);}); }
            }
            budget.check(cancelled::get);
            var artifacts=board.snapshot(actor);
            Artifact answer=artifacts.getOrDefault("recovery",artifacts.getOrDefault("verification",artifacts.getOrDefault("direct",artifacts.getOrDefault("maintenance",Artifact.note("Chưa đủ dữ liệu để hoàn tất yêu cầu.")))));
            State finalState=(answer.verdict()==Verdict.VERIFIED || answer.verdict()==Verdict.PARTIALLY_VERIFIED)
                    && !answer.facts().containsKey("recovery") && steps.stream().noneMatch(s->s.state()==State.FAILED) ? State.COMPLETED : State.PARTIALLY_COMPLETED;
            var sources=sources(answer);
            var outcome=new Outcome(id,finalState,ModelText.redact(answer.text()),answer.verdict(),sources,answer.chunks().stream().map(Chunk::id).toList(),steps,
                    answer.facts().getOrDefault("provider","deterministic"),(System.nanoTime()-started)/1_000_000,budget.modelCalls());
            validateSources(sources); finish(id,owner,finalState,outcome);
        } catch(Exception failure) {
            State state=cancelled.get() || Thread.currentThread().isInterrupted() || failure instanceof AssistantFailure af && af.status==499 ? State.CANCELLED
                    : failure instanceof AssistantFailure af && af.status==504 ? State.EXPIRED : State.FAILED;
            String code=failure instanceof AssistantFailure af ? af.code : "WORKFLOW_FAILURE";
            finish(id,owner,state,new Outcome(id,state,"Không thể hoàn tất workflow: "+code,
                    failure instanceof AssistantFailure af && af.status==403 ? Verdict.SECURITY_BLOCKED : Verdict.REJECTED,
                    List.of(),List.of(),steps,"none",(System.nanoTime()-started)/1_000_000,budget==null?0:budget.modelCalls()));
        }
    }
    private Artifact runTask(Task task,Context ctx,SecurityContext captured) throws Exception {
        SecurityContext local=SecurityContextHolder.createEmptyContext(); local.setAuthentication(captured.getAuthentication());
        SecurityContextHolder.setContext(local);
        try(LocalOnlyScope ignored=LocalOnlyScope.open()) {
            ctx=new Context(ctx.workflowId(),identity(ctx.identity().ownerId()),ctx.question(),ctx.sessionId(),ctx.inputs(),ctx.budget(),ctx.cancelled());
            var agent=registry.require(task.agentId(),identity(ctx.identity().ownerId()));
            if(task.agentId().equals("retrieval") && security!=null) {
                var restored=restoreEvidence(ctx,task.id());
                if(restored.isPresent()) return restored.get();
            }
            if(circuitUntil.getOrDefault(task.agentId(),0L)>System.currentTimeMillis()) throw new IllegalStateException("Agent circuit open");
            int attempts=0;
            while(true) {
                ctx.check();
                store.event(ctx.workflowId(),task.id(),task.agentId(),"TASK_ATTEMPT",State.RUNNING.name(),0,Map.of("attempt",attempts+1));
                try {
                    Artifact result=agent.execute(ctx);
                    if(result==null || result.text().length()>24000 || result.chunks().size()>10) throw new IllegalArgumentException("Invalid agent output");
                    failureCounts.computeIfAbsent(task.agentId(),k->new AtomicInteger()).set(0);
                    var facts=new HashMap<>(result.facts()); facts.put("attempts",Integer.toString(attempts+1));
                    return new Artifact(result.text(),result.chunks(),result.verdict(),facts);
                } catch(RuntimeException failure) {
                    if(failure instanceof AssistantFailure af && (af.status<500 || af.status==504)) throw failure;
                    if(failureCounts.computeIfAbsent(task.agentId(),k->new AtomicInteger()).incrementAndGet()>=3)
                        circuitUntil.put(task.agentId(),System.currentTimeMillis()+30000);
                    if(agent.descriptor().needsModel() || attempts++>=agent.descriptor().retries()) throw failure;
                }
            }
        } finally {SecurityContextHolder.clearContext();}
    }
    private void reportFailure(Task task,String id,Identity actor,String code) {
        // Record genuine caller permissions; never use the ADMIN-default IncidentSignal factory.
        var signal=new IncidentSignal("agent9:"+task.agentId(),code,"Collaboration task failed",id,null,task.id(),id+":"+task.id(),null,
                Long.toString(actor.ownerId()),actor.roles(),true,1,0,0,Map.of(),Instant.now().toString());
        try { failures.handleAndLearnFromFailure(signal,false); } catch(RuntimeException ignored) { /* workflow journal remains authoritative */ }
    }
    private Optional<Artifact> restoreEvidence(Context ctx,String taskId) {
        var references=store.checkpointEvidence(ctx.workflowId(),ctx.identity().ownerId(),taskId);
        if(references.isEmpty()) return Optional.empty();
        var chunks=new ArrayList<Chunk>();
        try {
            for(var reference:references) {
                ctx.check();
                var rows=evidenceStore.query("select * from assistant_chunks where id=?",AssistantStore.CHUNK,reference.chunkId());
                if(rows.size()!=1) return Optional.empty();
                var chunk=rows.getFirst();var index=evidenceStore.index(chunk.indexId());access.requireCurrent(index);
                if(!"PUBLIC".equals(index.scopeType()) || !chunk.indexId().equals(reference.indexId()) || !AssistantAccessPolicy.hash(chunk.content()).equals(reference.contentHash())) return Optional.empty();
                var check=security.validateDataChannel(ctx.workflowId(),com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity.RAG_AGENT,
                        ctx.identity().ownerId(),ctx.identity().roles(),com.hieu.edurepo.assistant.security.agent.SecurityDecision.InjectionSource.RAG_CHUNK,chunk.content());
                if(check.action()!=com.hieu.edurepo.assistant.security.agent.SecurityDecision.DecisionAction.ALLOW) return Optional.empty();
                chunks.add(chunk);
            }
            return Optional.of(new Artifact("",chunks,Verdict.PARTIALLY_VERIFIED,Map.of("checkpoint","RESTORED_AFTER_REVALIDATION")));
        } catch(AssistantFailure inaccessible) {return Optional.empty();}
    }
    private List<Source> sources(Artifact answer) {
        if(answer.chunks().isEmpty()) return List.of();
        var validated=new CitationValidationService().validate(answer.text(),answer.chunks());
        var out=new ArrayList<Source>();
        for(Integer number:validated.sourceNumbers()) {
            var chunk=answer.chunks().get(number-1); var index=evidenceStore.index(chunk.indexId()); var doc=access.document(index.documentId());
            out.add(new Source(number,doc.title(),index.versionNumber(),chunk.pageNumber(),chunk.section(),ModelText.redact(chunk.content()),
                    "/view/"+index.documentId()+(chunk.pageNumber()==null?"":"#page="+chunk.pageNumber()),index.documentId(),chunk.id(),index.id(),"und","und",
                    chunk.startOffset(),chunk.endOffset(),chunk.paragraphNumber(),chunk.tableIndex(),chunk.startLine(),chunk.endLine(),chunk.locationType(),
                    chunk.textHash(),"HIGHLIGHT_UNAVAILABLE",doc.versionId(),chunk.pageWidth(),chunk.pageHeight(),List.of()));
        }
        return List.copyOf(out);
    }
    private void validateSources(List<Source> sources) {
        for(var source:sources) {
            var index=evidenceStore.index(source.indexId()); access.requireCurrent(index);
            if(!"PUBLIC".equals(index.scopeType()) || index.documentId()!=source.documentId() || !Objects.equals(index.versionId(),source.versionId())) throw AssistantFailure.missing();
        }
    }
    public List<Chunk> currentEvidence(Outcome outcome) {
        validateSources(outcome.sources());
        var chunks=new ArrayList<Chunk>();
        for(String id:outcome.evidenceChunkIds()) {
            var found=evidenceStore.query("select * from assistant_chunks where id=?",AssistantStore.CHUNK,id);
            if(found.size()!=1) throw AssistantFailure.missing();
            chunks.add(found.getFirst());
        }
        var current=retrieval.revalidateGlobal(new DocumentRetrievalService.Context(chunks,"",false)).chunks();
        if(!current.stream().map(Chunk::id).toList().equals(outcome.evidenceChunkIds())) throw AssistantFailure.missing();
        return current;
    }
    private void finish(String id,long owner,State state,Outcome result) {
        for(int i=0;i<3;i++) { var current=store.owned(id,owner); if(current.state().terminal() || store.transition(current,state,result)) return; }
    }
    private void requireEnabled() { if(!enabled) throw new AssistantFailure(503,"COLLABORATION_DISABLED","Phase 09 chưa được bật."); }
    public Optional<Outcome> tryChat(long owner,String question,String session,String requestKey,java.util.function.BooleanSupplier cancelled) {
        if(owner<=0 || !enabled || !chatEnabled || !com.hieu.edurepo.assistant.service.QueryNormalizationService.fold(question).matches("(?s).*(so sanh|phan tich|nghien cuu|tong hop).*") || requestKey==null) return Optional.empty();
        var snapshot=submit(owner,question,session,Profile.DEEP,requestKey);
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs+1000);
        try {
            while(!snapshot.state().terminal() && System.nanoTime()<deadline) {
                if(cancelled.getAsBoolean()) {cancel(snapshot.id(),owner);throw new AssistantFailure(499,"CANCELLED","Đã dừng workflow.");}
                Thread.sleep(50); snapshot=store.owned(snapshot.id(),owner);
            }
            if(!snapshot.state().terminal()) {cancel(snapshot.id(),owner);throw new AssistantFailure(504,"WORKFLOW_TIMEOUT","Workflow đã hết thời gian.");}
            return Optional.ofNullable(view(snapshot.id(),owner).outcome());
        } catch(InterruptedException interrupted) { cancel(snapshot.id(),owner); Thread.currentThread().interrupt(); throw new AssistantFailure(499,"CANCELLED","Đã dừng workflow."); }
    }
    public List<Map<String,Object>> registryView() {return registry.descriptors().stream().map(d->Map.<String,Object>of("descriptor",d,"enabled",registry.enabled(d.id()))).toList();}
    public void configure(String id,boolean active) {
        var descriptor=registry.descriptors().stream().filter(d->d.id().equals(id)).findFirst().orElseThrow(AssistantFailure::missing);
        store.configure(descriptor,active); registry.setEnabled(id,active);
    }
    public Map<String,Object> overview() { return Map.of("enabled",enabled,"chatEnabled",chatEnabled,"registry",registryView(),"workflows",store.recent(),
            "metrics",store.metrics(),"active",running.size(),"queued",workflows.getQueue().size(),"resources",resources.sampleNow().toDisplayMap()); }
    public Map<String,Object> nightlyDigest() {
        if(!enabled) return Map.of("status","DISABLED");
        if(!running.isEmpty() || !resources.isHeavyMaintenanceAllowed()) return Map.of("status","DEFERRED_USER_FIRST");
        int expired=store.expireAndRetain(System.currentTimeMillis()-86400000L,System.currentTimeMillis()-30L*86400000L);
        return Map.of("status","COMPLETED","expired",expired,"metrics",store.metrics(),"openCircuits",Map.copyOf(circuitUntil));
    }
    @PreDestroy public void close() { running.values().forEach(f->f.set(true));workflowJobs.values().forEach(f->f.cancel(true));workflows.shutdownNow();workers.shutdownNow(); }
}
