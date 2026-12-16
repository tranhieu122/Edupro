package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

/** Durable checkpoints contain safe outputs and source references, never prompts or chunk bodies. */
@Repository
public class CollaborationStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public CollaborationStore(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }
    public Snapshot create(Identity actor, String session, Profile profile, String question, String requestKey) {
        String key = AssistantAccessPolicy.hash(requestKey);
        String hash = AssistantAccessPolicy.hash(profile + ":" + Objects.toString(session, "") + ":" + question);
        String id = UUID.randomUUID().toString(); long now = System.currentTimeMillis();
        try {
            jdbc.update("insert into agent9_workflows(workflow_id,owner_id,session_id,request_key,request_hash,profile,state,question,created_at,updated_at,lock_version) values(?,?,?,?,?,?,?,?,?,?,0)",
                    id, actor.ownerId(), session, key, hash, profile.name(), State.CREATED.name(), question, now, now);
        } catch (DuplicateKeyException duplicate) {
            var rows = jdbc.queryForList("select workflow_id, request_hash from agent9_workflows where owner_id=? and request_key=?", actor.ownerId(), key);
            if (rows.isEmpty() || !hash.equals(rows.getFirst().get("request_hash")))
                throw new AssistantFailure(409, "IDEMPOTENCY_CONFLICT", "Mã yêu cầu đã được dùng cho nội dung khác.");
            id = rows.getFirst().get("workflow_id").toString();
        }
        return owned(id, actor.ownerId());
    }
    public Snapshot owned(String id, long owner) {
        var rows = jdbc.query("select * from agent9_workflows where workflow_id=? and owner_id=?", (r,n) -> new Snapshot(
                r.getString("workflow_id"), r.getLong("owner_id"), r.getString("session_id"), Profile.valueOf(r.getString("profile")),
                State.valueOf(r.getString("state")), r.getLong("created_at"), r.getLong("updated_at"), r.getInt("lock_version"),
                r.getString("question"), decode(r.getString("outcome_json"))), id, owner);
        if (rows.isEmpty()) throw AssistantFailure.missing();
        return rows.getFirst();
    }
    public boolean transition(Snapshot expected, State next, Outcome outcome) {
        if (!expected.state().allows(next)) return false;
        return jdbc.update("update agent9_workflows set state=?,outcome_json=?,updated_at=?,lock_version=lock_version+1 where workflow_id=? and owner_id=? and lock_version=?",
                next.name(), outcome == null ? null : encode(outcome), System.currentTimeMillis(), expected.id(), expected.ownerId(), expected.version()) == 1;
    }
    public void event(String workflow, String task, String agent, String type, String state, long duration, Map<String, ?> payload) {
        jdbc.update("insert into agent9_journal(event_id,workflow_id,task_id,agent_id,event_type,state,duration_ms,payload_json,created_at) values(?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), workflow, task, agent, type, state, duration, encode(payload), System.currentTimeMillis());
    }
    public List<Map<String,Object>> recent() {
        return jdbc.queryForList("select workflow_id,owner_id,profile,state,created_at,updated_at,lock_version from agent9_workflows order by created_at desc limit 100");
    }
    public List<Map<String,Object>> adminTrace(String id) {
        return jdbc.queryForList("select task_id,agent_id,event_type,state,duration_ms,payload_json,created_at from agent9_journal where workflow_id=? order by created_at,event_id limit 200",id);
    }
    public List<EvidenceReference> checkpointEvidence(String workflow,long owner,String task) {
        owned(workflow,owner);
        var rows=jdbc.queryForList("select payload_json from agent9_journal where workflow_id=? and task_id=? and event_type='TASK_RESULT' and state='COMPLETED' order by created_at desc limit 1",workflow,task);
        if(rows.isEmpty()) return List.of();
        var references=json.readTree(rows.getFirst().get("payload_json").toString()).path("evidenceReferences");
        if(!references.isArray() || references.size()>10) return List.of();
        var result=new ArrayList<EvidenceReference>();
        for(var reference:references) result.add(new EvidenceReference(reference.path("chunkId").asString(),reference.path("indexId").asString(),reference.path("contentHash").asString()));
        return List.copyOf(result);
    }
    public List<Map<String,Object>> trace(String id, long owner) {
        owned(id, owner);
        return jdbc.queryForList("select task_id,agent_id,event_type,state,duration_ms,payload_json,created_at from agent9_journal where workflow_id=? order by created_at,event_id limit 200", id);
    }
    public Map<String,Object> metrics() {
        return Map.of("states", jdbc.queryForList("select state,count(*) as total from agent9_workflows group by state"),
                "agents", jdbc.queryForList("select agent_id,state,count(*) as total,avg(duration_ms) as average_ms from agent9_journal where event_type='TASK_RESULT' group by agent_id,state"));
    }
    public int recoverInterrupted() {
        return jdbc.update("update agent9_workflows set state='RECOVERING',lock_version=lock_version+1,updated_at=? where state in ('CREATED','PLANNING','QUEUED','RUNNING','VERIFYING','WAITING_FOR_DEPENDENCY')", System.currentTimeMillis());
    }
    public void configure(Descriptor d, boolean enabled) {
        int changed = jdbc.update("update agent9_registry_settings set enabled=?,agent_version=?,updated_at=? where agent_id=?", enabled, d.version(), System.currentTimeMillis(), d.id());
        if (changed == 0) jdbc.update("insert into agent9_registry_settings(agent_id,enabled,agent_version,updated_at) values(?,?,?,?)", d.id(), enabled, d.version(), System.currentTimeMillis());
    }
    public List<Map<String,Object>> settings() { return jdbc.queryForList("select agent_id,enabled from agent9_registry_settings"); }
    public int expireAndRetain(long expiredBefore, long deleteBefore) {
        int changed = jdbc.update("update agent9_workflows set state='EXPIRED',lock_version=lock_version+1 where state in ('RECOVERING','WAITING_FOR_APPROVAL') and updated_at<?", expiredBefore);
        jdbc.update("delete from agent9_journal where workflow_id in (select workflow_id from agent9_workflows where updated_at<? and state in ('COMPLETED','PARTIALLY_COMPLETED','FAILED','CANCELLED','EXPIRED'))", deleteBefore);
        jdbc.update("delete from agent9_workflows where updated_at<? and state in ('COMPLETED','PARTIALLY_COMPLETED','FAILED','CANCELLED','EXPIRED')", deleteBefore);
        return changed;
    }
    private String encode(Object value) { return json.writeValueAsString(value); }
    private Outcome decode(String value) { return value == null ? null : json.readValue(value, Outcome.class); }
}
