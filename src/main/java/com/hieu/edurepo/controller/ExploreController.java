package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.DiscoveryDtos.ExplorePageData;
import com.hieu.edurepo.dto.DiscoveryDtos.FacultyDetailData;
import com.hieu.edurepo.dto.DiscoveryDtos.TrendingPeriod;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DiscoveryService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Controller serving EduRepo Discovery Experience 12.0 routes:
 * <ul>
 *   <li>{@code GET /explore} — Discovery homepage with faculties, departments, categories,
 *       intelligent topics, trending documents, recently published, and personalized recommendations.</li>
 *   <li>{@code GET /explore/faculty/{id}} — Faculty detail experience with child departments,
 *       categories, top topics, popular docs, and recently published docs.</li>
 * </ul>
 */
@Controller
@RequestMapping("/explore")
public class ExploreController {

    private final DiscoveryService discoveryService;

    public ExploreController(DiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    /**
     * Renders the Discovery homepage ({@code public/explore}).
     *
     * @param period    optional trending window ({@code DAY}, {@code WEEK}, {@code MONTH}); defaults to {@code WEEK}.
     * @param principal authenticated user principal (null for guests).
     * @param model     Thymeleaf model.
     * @return view name {@code public/explore}.
     */
    @GetMapping
    public String explore(@RequestParam(required = false) String period,
                          @AuthenticationPrincipal CustomUserPrincipal principal,
                          Model model) {
        Long userId = principal != null ? principal.getId() : null;
        ExplorePageData data = discoveryService.loadExplorePage(period, userId);

        model.addAttribute("activeNav", "explore");
        model.addAttribute("discovery", data);
        model.addAttribute("selectedPeriod", data.selectedPeriod());
        model.addAttribute("trendingPeriods", TrendingPeriod.values());
        model.addAttribute("faculties", data.faculties());
        model.addAttribute("departments", data.departments());
        model.addAttribute("categories", data.categories());
        model.addAttribute("topics", data.topics());
        model.addAttribute("heroSuggestions", data.heroSuggestions());
        model.addAttribute("trendingDocuments", data.trendingDocuments());
        model.addAttribute("recentDocuments", data.recentDocuments());
        model.addAttribute("personalizedDocuments", data.personalizedDocuments());
        model.addAttribute("personalized", data.personalized());
        model.addAttribute("personalizationHint", data.personalizationHint());

        return "public/explore";
    }

    /**
     * Renders the Faculty Detail Discovery page ({@code public/explore-faculty}).
     * Returns HTTP 404 via {@code GlobalExceptionHandler} when the faculty does not exist or is inactive.
     *
     * @param id    faculty ID.
     * @param model Thymeleaf model.
     * @return view name {@code public/explore-faculty}.
     */
    @GetMapping("/faculty/{id}")
    public String exploreFaculty(@PathVariable Long id, Model model) {
        FacultyDetailData detail = discoveryService.loadFacultyDetail(id);

        model.addAttribute("activeNav", "explore");
        model.addAttribute("facultyDetail", detail);
        model.addAttribute("faculty", detail.faculty());
        model.addAttribute("departments", detail.departments());
        model.addAttribute("categories", detail.categories());
        model.addAttribute("topics", detail.topics());
        model.addAttribute("popularDocuments", detail.popularDocuments());
        model.addAttribute("recentDocuments", detail.recentDocuments());
        model.addAttribute("repositoryUrl", detail.repositoryUrl());

        return "public/explore-faculty";
    }
}
