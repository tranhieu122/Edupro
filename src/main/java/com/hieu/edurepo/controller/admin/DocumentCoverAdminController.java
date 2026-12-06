package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.service.DocumentCoverService;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/** Explicit, repeatable 20-document batches; no PDF work occurs in an HTTP request. */
@Controller
@RequestMapping("/admin/document-covers")
@PreAuthorize("hasRole('ADMIN')")
public class DocumentCoverAdminController {
    private final DocumentRepository documents;
    private final DocumentCoverService covers;

    public DocumentCoverAdminController(DocumentRepository documents, DocumentCoverService covers) {
        this.documents = documents;
        this.covers = covers;
    }

    @GetMapping
    public String manage(Model model) {
        model.addAttribute("coverStatistics", covers.statistics());
        return "admin/document-covers";
    }

    @GetMapping("/status")
    @ResponseBody
    public Map<String, Long> status() { return covers.statistics(); }

    @PostMapping("/backfill")
    public String backfill(@RequestParam(defaultValue = "0") int page, RedirectAttributes redirect) {
        if (page < 0) throw new IllegalArgumentException("Trang không hợp lệ");
        var batch = documents.findAll(PageRequest.of(page, 20));
        int queued = 0;
        for (Document document : batch.getContent()) {
            if (covers.exists(document.getManualCoverKey())) continue;
            if (covers.enqueue(document.getFilePath(), document.getFileType())) queued++;
        }
        redirect.addFlashAttribute("coverQueued", queued);
        redirect.addFlashAttribute("coverPage", page);
        if (batch.hasNext()) redirect.addFlashAttribute("coverNextPage", page + 1);
        return "redirect:/admin/document-covers";
    }
}
