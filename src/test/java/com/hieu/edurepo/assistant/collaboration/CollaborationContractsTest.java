package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.enums.RoleName;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

class CollaborationContractsTest {
    final Identity actor=new Identity(1,Set.of(RoleName.USER));
    static SpecialistAgent agent(String id,Set<RoleName> roles) {
        return new SpecialistAgent() {
            public Descriptor descriptor() { return new Descriptor(id,id,"9.0",Set.of(id),Set.of(),Set.of(),roles,1000,0,0,false,true); }
            public Artifact execute(Context context) {context.check();return Artifact.note(id);}
        };
    }
    @Test void duplicateAgentIdsAreRejected() {assertThrows(IllegalArgumentException.class,()->new CollaborationRegistry(List.of(agent("alpha",Set.of()),agent("alpha",Set.of()))));}
    @Test void disabledAgentsCannotBeScheduled() {var r=new CollaborationRegistry(List.of(agent("alpha",Set.of())));r.setEnabled("alpha",false);assertThrows(IllegalStateException.class,()->r.require("alpha",actor));}
    @Test void delegationDoesNotGrantAdmin() {var r=new CollaborationRegistry(List.of(agent("admin",Set.of(RoleName.ADMIN))));assertThrows(RuntimeException.class,()->r.require("admin",actor));}
    @Test void dependencyCyclesAreRejectedBeforeExecution() {
        var r=new CollaborationRegistry(List.of(agent("alpha",Set.of())));
        var plan=new Plan(Profile.DEEP,List.of(new Task("one","alpha",List.of("two"),false),new Task("two","alpha",List.of("one"),false)),1,1);
        assertThrows(IllegalArgumentException.class,()->new CollaborationPlanner().validateAndOrder(plan,r,actor));
    }
    @Test void unknownDependenciesAreRejected() {
        var r=new CollaborationRegistry(List.of(agent("alpha",Set.of())));
        assertThrows(IllegalArgumentException.class,()->new CollaborationPlanner().validateAndOrder(new Plan(Profile.FAST,List.of(new Task("one","alpha",List.of("missing"),false)),1,0),r,actor));
    }
    @Test void graphIsTopologicallyOrdered() {
        var r=new CollaborationRegistry(List.of(agent("alpha",Set.of())));
        var ordered=new CollaborationPlanner().validateAndOrder(new Plan(Profile.DEEP,List.of(new Task("two","alpha",List.of("one"),false),new Task("one","alpha",List.of(),false)),1,1),r,actor);
        assertEquals(List.of("one","two"),ordered.stream().map(Task::id).toList());
    }
    @Test void plansCannotGrowWithoutBound() {
        var r=new CollaborationRegistry(List.of(agent("alpha",Set.of())));
        var tasks=java.util.stream.IntStream.range(0,11).mapToObj(i->new Task("t"+i,"alpha",List.of(),false)).toList();
        assertThrows(IllegalArgumentException.class,()->new CollaborationPlanner().validateAndOrder(new Plan(Profile.DEEP,tasks,1,1),r,actor));
    }
    @Test void modelAndTokenBudgetsAreHardLimits() {var b=new ExecutionBudget(1000,1,10);b.reserveModel(10);assertThrows(RuntimeException.class,()->b.reserveModel(1));}
    @Test void inputBudgetRejectsOversizedContext() {var b=new ExecutionBudget(1000,1,10);assertThrows(RuntimeException.class,()->b.reserveModel(11));}
    @Test void cancellationInterruptsBeforeExecution() {assertThrows(RuntimeException.class,()->new ExecutionBudget(1000,1,10).check(()->true));}
    @Test void blackboardIsPrivateAndImmutable() {
        var b=new WorkflowBlackboard(1,"wf");var msg=message("m1",1,Instant.now().plusSeconds(20));
        assertTrue(b.receive(msg,Artifact.note("source"),actor));assertFalse(b.receive(msg,Artifact.note("replacement"),actor));
        assertThrows(SecurityException.class,()->b.snapshot(new Identity(2,Set.of(RoleName.ADMIN))));
        assertThrows(IllegalStateException.class,()->b.receive(message("m2",1,Instant.now().plusSeconds(20)),Artifact.note("replacement"),actor));
        assertEquals("source",b.snapshot(actor).get("task").text());
    }
    @Test void forgedExpiredAndOversizedMessagesAreRejected() {
        var b=new WorkflowBlackboard(1,"wf");
        assertThrows(SecurityException.class,()->b.receive(message("m",2,Instant.now().plusSeconds(20)),Artifact.note("x"),actor));
        assertThrows(IllegalArgumentException.class,()->b.receive(message("m",1,Instant.EPOCH),Artifact.note("x"),actor));
    }
    private Message message(String id,long owner,Instant expiry) {return new Message(id,"wf","wf","task","retrieval","supervisor",MessageType.TASK_RESULT,owner,null,"1",expiry,Map.of());}
    @Test void greetingPlanDoesNotInvokeAModel() {
        var p=new CollaborationPlanner().plan("xin chào",Profile.FAST);
        assertEquals(List.of("security","direct"),p.tasks().stream().map(Task::agentId).toList());
    }
    @Test void deepModeAddsResearchAndKeepsOneModelCall() {var p=new CollaborationPlanner().plan("So sánh Java và Python",Profile.DEEP);assertTrue(p.tasks().stream().anyMatch(t->t.agentId().equals("research")));assertEquals(1,p.maxModelCalls());}
    @Test void mathUsesDeterministicTools() {var p=new CollaborationPlanner().plan("2+2",Profile.FAST);assertTrue(p.tasks().stream().anyMatch(t->t.agentId().equals("tools")));assertFalse(p.tasks().stream().anyMatch(t->t.agentId().equals("reasoning")));}
    @Test void terminalWorkflowsCannotBeReopened() {for(State s:State.values()) assertFalse(State.COMPLETED.allows(s));assertFalse(State.CREATED.allows(State.COMPLETED));}
    @Test void disablingOptionalAgentsPreservesTheRemainingDependencies() {
        var registry=new CollaborationRegistry(List.of(agent("alpha",Set.of()),agent("beta",Set.of())));registry.setEnabled("alpha",false);
        var plan=new Plan(Profile.STANDARD,List.of(new Task("one","alpha",List.of(),true),new Task("two","beta",List.of("one"),false)),1,1);
        var ordered=new CollaborationPlanner().validateAndOrder(plan,registry,actor);assertEquals(1,ordered.size());assertTrue(ordered.getFirst().dependencies().isEmpty());
    }
    @Test void forgedSenderAndOversizedPayloadAreRejected() {
        var b=new WorkflowBlackboard(1,"wf",Map.of("task","retrieval"));
        var forged=new Message("m","wf","wf","task","attacker","supervisor",MessageType.TASK_RESULT,1,null,"1",Instant.now().plusSeconds(20),Map.of());
        assertThrows(SecurityException.class,()->b.receive(forged,Artifact.note("x"),actor));
        var oversized=new Message("m","wf","wf","task","retrieval","supervisor",MessageType.TASK_RESULT,1,null,"1",Instant.now().plusSeconds(20),Map.of("x","x".repeat(4097)));
        assertThrows(IllegalArgumentException.class,()->b.receive(oversized,Artifact.note("x"),actor));
    }
}
