package com.hieu.edurepo.assistant;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
/** Trả về template workspace của chatbot; dữ liệu được tải tiếp qua API. */
@Controller
public class AssistantPageController {
    @GetMapping("/assistant")
    public String page(@RequestParam(required = false) String sessionId, Model model) {
        model.addAttribute("restoringSession", sessionId != null && !sessionId.isBlank());
        return "assistant/workspace";
    }
}
