package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.dto.AssistantData.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.scheduler.GpuExecutionManager;
import com.hieu.edurepo.assistant.security.agent.SecurityAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.RoleName;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

class CollaborationAgentAdaptersTest {
    final CollaborationAgents agents=new CollaborationAgents();
    final DocumentRetrievalService retrieval=mock(DocumentRetrievalService.class);
    final SecurityAgentService security=mock(SecurityAgentService.class);
    final ChatGenerationProvider local=mock(ChatGenerationProvider.class);
    final GpuExecutionManager gpu=mock(GpuExecutionManager.class);
    final Chunk chunk=new Chunk("c1","i1",1,2,"Spring Boot","Spring Boot embeds a web server and runs Java applications independently.");
    final GroundedAnswerValidator validator=new GroundedAnswerValidator(new CitationValidationService());
    @BeforeEach void setup() {
        when(retrieval.revalidateGlobal(any())).thenAnswer(invocation->invocation.getArgument(0));
        when(security.validateDataChannel(anyString(),any(),anyLong(),anySet(),any(),anyString())).thenReturn(SecurityEvaluation.allow("OK","OK"));
        when(security.validateFinalOutput(anyString(),any(),anyLong(),anySet(),anyString())).thenReturn(SecurityEvaluation.allow("OK","OK"));
    }
    Context context(Map<String,Artifact> inputs) {return new Context("workflow",new Identity(1,Set.of(RoleName.USER)),"What does Spring Boot embed?",null,inputs,new ExecutionBudget(10000,1,3000),()->false);}
    Artifact evidence() {return new Artifact("",List.of(chunk),Verdict.PARTIALLY_VERIFIED,Map.of());}
    @Test void maliciousRequestIsRejectedBeforeAnyWork() {
        when(security.validateUserRequest(anyString(),any(),anyLong(),anySet(),anyString())).thenReturn(SecurityEvaluation.deny(RiskLevel.CRITICAL,"INJECTION","Blocked",List.of()));
        assertThrows(AssistantFailure.class,()->agents.collaborationSecurity(security,new com.hieu.edurepo.assistant.agent.AgentPermissionGuard()).execute(context(Map.of())));
        verifyNoInteractions(local,retrieval);
    }
    @Test void alteredEvidenceIsNotAssignedOriginalSourceCoordinates() {
        when(retrieval.retrieveAny(anyString(),isNull())).thenReturn(new DocumentRetrievalService.Context(List.of(chunk),"",false));
        when(security.validateDataChannel(anyString(),any(),anyLong(),anySet(),any(),anyString())).thenReturn(SecurityEvaluation.sanitize(RiskLevel.HIGH,"INJECTION","Sanitized","replacement",List.of()));
        assertTrue(agents.collaborationRetrieval(retrieval,security).execute(context(Map.of())).chunks().isEmpty());
    }
    @Test void permittedEvidencePreservesIdsPagesAndOffsets() {
        when(retrieval.retrieveAny(anyString(),isNull())).thenReturn(new DocumentRetrievalService.Context(List.of(chunk),"",false));
        assertEquals(chunk,agents.collaborationRetrieval(retrieval,security).execute(context(Map.of())).chunks().getFirst());
    }
    @Test void missingEvidenceNeverCallsLocalModel() {
        var result=agents.collaborationReasoning(local).execute(context(Map.of("retrieval",Artifact.note(""))));
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE,result.verdict());verifyNoInteractions(local,gpu);
    }
    @Test void reasoningUsesConfiguredChatProviderOnce() throws Exception {
        when(local.generate(anyString(),anyString(),anyString(),anyLong())).thenReturn(new ProviderAnswer("Spring Boot embeds a web server [1].","ANSWER","chatApi:fixture","LOCAL","local",true,0.8));
        var ctx=context(Map.of("retrieval",evidence()));
        assertEquals(1,agents.collaborationReasoning(local).execute(ctx).chunks().size());
        assertEquals(1,ctx.budget().modelCalls());verify(local,times(1)).generate(anyString(),anyString(),anyString(),anyLong());
    }
    @Test void inventedCitationIsRejectedByActualCitationValidator() {
        var draft=new Artifact("Spring Boot embeds a web server [99].",List.of(chunk),Verdict.NEEDS_REVISION,Map.of());
        assertThrows(AssistantFailure.class,()->agents.collaborationVerification(validator,retrieval,security).execute(context(Map.of("reasoning",draft))));
    }
    @Test void supportedAnswerRetainsEvidenceAndIndependentVerification() {
        var draft=new Artifact("Spring Boot embeds a web server [1].",List.of(chunk),Verdict.NEEDS_REVISION,Map.of());
        var verified=agents.collaborationVerification(validator,retrieval,security).execute(context(Map.of("reasoning",draft)));
        assertEquals(Verdict.PARTIALLY_VERIFIED,verified.verdict());assertEquals(List.of(chunk),verified.chunks());
    }
    @Test void contradictorySourcesAreReportedWithoutMajorityVote() {
        var draft=new Artifact("Spring Boot embeds a web server [1].",List.of(chunk),Verdict.NEEDS_REVISION,Map.of());
        var conflict=new Artifact("",List.of(chunk),Verdict.CONTRADICTORY_EVIDENCE,Map.of());
        var verified=agents.collaborationVerification(validator,retrieval,security).execute(context(Map.of("reasoning",draft,"research",conflict)));
        assertEquals(Verdict.CONTRADICTORY_EVIDENCE,verified.verdict());assertTrue(verified.text().contains("mâu thuẫn"));
    }
    @Test void outputDlpCannotBeOverruledBySuccessfulCitations() {
        var draft=new Artifact("Spring Boot embeds a web server [1].",List.of(chunk),Verdict.NEEDS_REVISION,Map.of());
        when(security.validateFinalOutput(anyString(),any(),anyLong(),anySet(),anyString())).thenReturn(SecurityEvaluation.deny(RiskLevel.CRITICAL,"DLP","Blocked",List.of()));
        assertThrows(AssistantFailure.class,()->agents.collaborationVerification(validator,retrieval,security).execute(context(Map.of("reasoning",draft))));
    }
    @Test void boundedRecoveryReturnsRealQuotesWithoutAnotherModelCall() {
        var planner=mock(AdvancedRagPlanner.class);when(planner.decomposeLocally(anyString(),eq(2))).thenReturn(List.of("Spring Boot"));
        when(retrieval.retrieveAny(anyString(),isNull())).thenReturn(new DocumentRetrievalService.Context(List.of(chunk),"",false));
        var output=agents.collaborationRecovery(retrieval,planner,validator,security).execute(context(Map.of("verification",new Artifact("Rejected",List.of(),Verdict.REJECTED,Map.of()))));
        assertEquals(Verdict.PARTIALLY_VERIFIED,output.verdict());assertTrue(output.text().contains(chunk.content()));
        verify(retrieval,times(1)).retrieveAny(anyString(),isNull());verifyNoInteractions(local);
    }
    @Test void recoveryIsSkippedWhenVerificationAlreadyPassed() {
        var planner=mock(AdvancedRagPlanner.class);var passed=new Artifact("Spring Boot embeds a web server [1].",List.of(chunk),Verdict.PARTIALLY_VERIFIED,Map.of());
        assertEquals(passed,agents.collaborationRecovery(retrieval,planner,validator,security).execute(context(Map.of("verification",passed))));verifyNoInteractions(retrieval,planner,local);
    }
}
