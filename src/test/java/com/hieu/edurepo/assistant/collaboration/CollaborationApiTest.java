package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:agent9-api;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.assistant.enabled=false","app.assistant.worker-enabled=false","app.assistant.collaboration.enabled=false"})
@AutoConfigureMockMvc
class CollaborationApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean CollaborationSupervisor supervisor;
    @MockitoBean CollaborationStore store;
    @Autowired com.hieu.edurepo.repository.UserRepository users;
    @Autowired com.hieu.edurepo.repository.RoleRepository roles;
    CustomUserPrincipal principal(RoleName role) {
        String name="agent9-"+UUID.randomUUID();
        User u=new User();u.setUsername(name);u.setEmail(name+"@example.test");u.setPassword("test-only");u.setEnabled(true);
        u.getRoles().add(roles.findByName(role).orElseGet(()->roles.saveAndFlush(new Role(role))));
        return CustomUserPrincipal.from(users.saveAndFlush(u));
    }
    @Test void userCannotAccessAdminTelemetry() throws Exception {
        mvc.perform(get("/api/admin/collaboration/overview").with(user(principal(RoleName.USER)))).andExpect(status().isForbidden());
    }
    @Test void mutationRequiresCsrf() throws Exception {
        mvc.perform(post("/api/assistant/collaboration/workflows").with(user(principal(RoleName.USER))).contentType("application/json")
                .content("{\"question\":\"hi\",\"profile\":\"FAST\",\"requestKey\":\"one\"}")).andExpect(status().isForbidden());
    }
    @Test void clientCannotChooseEffectiveOwner() throws Exception {
        var actor=principal(RoleName.USER);
        var snapshot=new Snapshot("wf",actor.getId(),null,Profile.FAST,State.QUEUED,1,1,0,"hi",null);
        when(supervisor.submit(actor.getId(),"hi",null,Profile.FAST,"one")).thenReturn(snapshot);
        mvc.perform(post("/api/assistant/collaboration/workflows").with(user(actor)).with(csrf()).contentType("application/json")
                .content("{\"question\":\"hi\",\"profile\":\"FAST\",\"requestKey\":\"one\",\"ownerId\":999}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.ownerId").value(actor.getId().intValue()));
        verify(supervisor).submit(actor.getId(),"hi",null,Profile.FAST,"one");
    }
    @Test void adminCanInspectMetadataAndDashboard() throws Exception {
        when(supervisor.overview()).thenReturn(Map.of("enabled",false,"active",0));
        mvc.perform(get("/api/admin/collaboration/overview").with(user(principal(RoleName.ADMIN)))).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get("/admin/agent-collaboration").with(user(principal(RoleName.ADMIN)))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("data-agent9")));
    }
    @Test void blankQuestionFailsBeforeService() throws Exception {
        mvc.perform(post("/api/assistant/collaboration/workflows").with(user(principal(RoleName.USER))).with(csrf()).contentType("application/json")
                .content("{\"question\":\"\",\"requestKey\":\"one\"}")).andExpect(status().isBadRequest());
    }
}
