package com.hieu.edurepo.assistant.collaboration;

import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;
public interface SpecialistAgent {
    Descriptor descriptor();
    Artifact execute(Context context);
}
