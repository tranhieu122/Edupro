package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.CourseFilter;
import com.hieu.edurepo.dto.CourseForm;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseFAQ;
import com.hieu.edurepo.entity.CourseSkill;
import com.hieu.edurepo.entity.CourseTool;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.entity.LearningObjective;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.service.CourseService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@Transactional
public class CourseServiceImpl implements CourseService {

    private final CourseRepository courseRepository;
    private final CategoryRepository categoryRepository;
    private final DepartmentRepository departmentRepository;
    private final FacultyRepository facultyRepository;
    private final com.hieu.edurepo.repository.CourseModuleRepository moduleRepository;
    private final com.hieu.edurepo.repository.CourseLessonRepository lessonRepository;
    private final com.hieu.edurepo.repository.CourseReviewRepository reviewRepository;
    private final com.hieu.edurepo.repository.CourseEnrollmentRepository enrollmentRepository;

    public CourseServiceImpl(CourseRepository courseRepository,
                             CategoryRepository categoryRepository,
                             DepartmentRepository departmentRepository,
                             FacultyRepository facultyRepository,
                             com.hieu.edurepo.repository.CourseModuleRepository moduleRepository,
                             com.hieu.edurepo.repository.CourseLessonRepository lessonRepository,
                             com.hieu.edurepo.repository.CourseReviewRepository reviewRepository) {
        this(courseRepository, categoryRepository, departmentRepository, facultyRepository, moduleRepository, lessonRepository, reviewRepository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CourseServiceImpl(CourseRepository courseRepository,
                             CategoryRepository categoryRepository,
                             DepartmentRepository departmentRepository,
                             FacultyRepository facultyRepository,
                             com.hieu.edurepo.repository.CourseModuleRepository moduleRepository,
                             com.hieu.edurepo.repository.CourseLessonRepository lessonRepository,
                             com.hieu.edurepo.repository.CourseReviewRepository reviewRepository,
                             com.hieu.edurepo.repository.CourseEnrollmentRepository enrollmentRepository) {
        this.courseRepository = courseRepository;
        this.categoryRepository = categoryRepository;
        this.departmentRepository = departmentRepository;
        this.facultyRepository = facultyRepository;
        this.moduleRepository = moduleRepository;
        this.lessonRepository = lessonRepository;
        this.reviewRepository = reviewRepository;
        this.enrollmentRepository = enrollmentRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<Course> getPublishedCourses(CourseFilter filter) {
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt");
        if ("rating".equalsIgnoreCase(filter.getSort())) {
            sort = Sort.by(Sort.Direction.DESC, "createdAt");
        } else if ("popular".equalsIgnoreCase(filter.getSort())) {
            sort = Sort.by(Sort.Direction.DESC, "createdAt");
        }

        Pageable pageable = PageRequest.of(Math.max(0, filter.getPage()), Math.max(1, filter.getSize()), sort);

        String keyword = (filter.getKeyword() != null && !filter.getKeyword().trim().isEmpty())
                ? filter.getKeyword().trim() : null;
        String language = (filter.getLanguage() != null && !filter.getLanguage().trim().isEmpty())
                ? filter.getLanguage().trim() : null;

        Page<Course> page = courseRepository.findPublishedCourses(
                keyword,
                filter.getCategoryId(),
                filter.getDepartmentId(),
                filter.getLevel(),
                language,
                pageable
        );

        List<Course> courses = page.getContent();
        if (!courses.isEmpty()) {
            List<Long> courseIds = courses.stream().map(Course::getId).toList();

            Map<Long, Integer> modCountMap = new java.util.HashMap<>();
            try {
                List<Object[]> modCounts = moduleRepository.countByCourseIds(courseIds);
                if (modCounts != null) {
                    for (Object[] row : modCounts) {
                        if (row[0] != null && row[1] != null) {
                            modCountMap.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
                        }
                    }
                }
            } catch (Exception ignored) {}

            Map<Long, Integer> lesCountMap = new java.util.HashMap<>();
            try {
                List<Object[]> lesCounts = lessonRepository.countByCourseIds(courseIds);
                if (lesCounts != null) {
                    for (Object[] row : lesCounts) {
                        if (row[0] != null && row[1] != null) {
                            lesCountMap.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
                        }
                    }
                }
            } catch (Exception ignored) {}

            Map<Long, Integer> revCountMap = new java.util.HashMap<>();
            Map<Long, Double> avgRatingMap = new java.util.HashMap<>();
            try {
                List<Object[]> revData = reviewRepository.countAndAverageByCourseIds(courseIds);
                if (revData != null) {
                    for (Object[] row : revData) {
                        if (row[0] != null) {
                            Long cId = ((Number) row[0]).longValue();
                            if (row[1] != null) revCountMap.put(cId, ((Number) row[1]).intValue());
                            if (row[2] != null) avgRatingMap.put(cId, ((Number) row[2]).doubleValue());
                        }
                    }
                }
            } catch (Exception ignored) {}

            for (Course c : courses) {
                if (c.getCategory() != null) c.getCategory().getName();
                if (c.getDepartment() != null) c.getDepartment().getName();

                if (modCountMap.containsKey(c.getId())) {
                    c.setModuleCount(modCountMap.get(c.getId()));
                } else {
                    c.setModuleCount((int) moduleRepository.countByCourseId(c.getId()));
                }

                if (lesCountMap.containsKey(c.getId())) {
                    c.setLessonCount(lesCountMap.get(c.getId()));
                } else {
                    c.setLessonCount((int) lessonRepository.countByCourseId(c.getId()));
                }

                if (revCountMap.containsKey(c.getId())) {
                    c.setReviewCount(revCountMap.get(c.getId()));
                } else {
                    c.setReviewCount((int) reviewRepository.countByCourseId(c.getId()));
                }

                if (avgRatingMap.containsKey(c.getId())) {
                    Double avg = avgRatingMap.get(c.getId());
                    c.setAverageRating(avg != null ? Math.round(avg * 10.0) / 10.0 : 5.0);
                } else {
                    Double avg = reviewRepository.getAverageRating(c.getId());
                    c.setAverageRating(avg != null ? Math.round(avg * 10.0) / 10.0 : 5.0);
                }
            }
        }

        return page;
    }

    @Override
    @Transactional(readOnly = true)
    public Course getBySlug(String slug) {
        Course course = courseRepository.findWithRelationsBySlug(slug)
                .or(() -> courseRepository.findBySlug(slug))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học với mã: " + slug));
        initializeCourseDetails(course);
        return course;
    }

    @Override
    @Transactional(readOnly = true)
    public Course getById(Long id) {
        Course course = courseRepository.findWithRelationsById(id)
                .or(() -> courseRepository.findById(id))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học ID: " + id));
        initializeCourseDetails(course);
        return course;
    }

    private void initializeCourseDetails(Course course) {
        if (course.getCategory() != null) course.getCategory().getName();
        if (course.getDepartment() != null) course.getDepartment().getName();
        if (course.getFaculty() != null) course.getFaculty().getName();
        if (course.getLearningObjectives() != null) course.getLearningObjectives().size();
        if (course.getSkills() != null) course.getSkills().size();
        if (course.getTools() != null) course.getTools().size();
        if (course.getFaqs() != null) course.getFaqs().size();

        // Use EntityGraph-optimized module repository to fetch all modules + lessons in 1 query
        List<com.hieu.edurepo.entity.CourseModule> loadedModules = moduleRepository.findByCourseIdOrderByDisplayOrderAsc(course.getId());
        if (loadedModules != null && !loadedModules.isEmpty()) {
            course.setModules(loadedModules);
            course.setModuleCount(loadedModules.size());
            course.setLessonCount(loadedModules.stream().mapToInt(m -> m.getLessons() != null ? m.getLessons().size() : 0).sum());
        } else {
            course.setModuleCount(0);
            course.setLessonCount(0);
        }

        long revCount = reviewRepository.countByCourseId(course.getId());
        course.setReviewCount((int) revCount);
        Double avg = reviewRepository.getAverageRating(course.getId());
        course.setAverageRating(avg != null ? Math.round(avg * 10.0) / 10.0 : 5.0);
    }

    @Override
    public Course createCourse(CourseForm form, User createdBy) {
        Course course = new Course();
        course.setTitle(form.getTitle().trim());
        
        String slug = (form.getSlug() != null && !form.getSlug().trim().isEmpty())
                ? generateUniqueSlug(form.getSlug().trim(), null)
                : generateUniqueSlug(form.getTitle(), null);
        course.setSlug(slug);

        applyCourseFormData(course, form);
        course.setCreatedBy(createdBy);

        if (form.getStatus() == CourseStatus.PUBLISHED) {
            course.setPublishedAt(LocalDateTime.now());
        }

        return courseRepository.save(course);
    }

    @Override
    public Course updateCourse(Long id, CourseForm form) {
        Course course = getById(id);
        course.setTitle(form.getTitle().trim());

        if (form.getSlug() != null && !form.getSlug().trim().isEmpty()) {
            String newSlug = form.getSlug().trim();
            if (!newSlug.equalsIgnoreCase(course.getSlug())) {
                course.setSlug(generateUniqueSlug(newSlug, id));
            }
        }

        applyCourseFormData(course, form);

        if (form.getStatus() == CourseStatus.PUBLISHED && course.getPublishedAt() == null) {
            course.setPublishedAt(LocalDateTime.now());
        }

        return courseRepository.save(course);
    }

    @Override
    public void publishCourse(Long id) {
        Course course = getById(id);
        course.setStatus(CourseStatus.PUBLISHED);
        if (course.getPublishedAt() == null) {
            course.setPublishedAt(LocalDateTime.now());
        }
        courseRepository.save(course);
    }

    @Override
    public void archiveCourse(Long id) {
        Course course = getById(id);
        course.setStatus(CourseStatus.ARCHIVED);
        courseRepository.save(course);
    }

    @Override
    public void deleteCourse(Long id) {
        Course course = getById(id);
        courseRepository.delete(course);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Course> getRecentPublishedCourses(int limit) {
        return courseRepository.findTopRecentPublished(PageRequest.of(0, limit));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<Course> getAllCoursesForAdmin(Pageable pageable) {
        Page<Course> page = courseRepository.findAllForAdmin(pageable);
        List<Course> courses = page.getContent();
        if (courses != null && !courses.isEmpty()) {
            List<Long> courseIds = courses.stream().map(Course::getId).toList();
            Map<Long, Integer> modCountMap = new java.util.HashMap<>();
            Map<Long, Integer> lesCountMap = new java.util.HashMap<>();
            Map<Long, Integer> enrollCountMap = new java.util.HashMap<>();

            try {
                List<Object[]> modRows = moduleRepository.countByCourseIds(courseIds);
                if (modRows != null) {
                    for (Object[] row : modRows) {
                        if (row != null && row.length >= 2 && row[0] != null && row[1] != null) {
                            modCountMap.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
                        }
                    }
                }
            } catch (Exception ignored) {}

            try {
                List<Object[]> lesRows = lessonRepository.countByCourseIds(courseIds);
                if (lesRows != null) {
                    for (Object[] row : lesRows) {
                        if (row != null && row.length >= 2 && row[0] != null && row[1] != null) {
                            lesCountMap.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
                        }
                    }
                }
            } catch (Exception ignored) {}

            if (enrollmentRepository != null) {
                try {
                    List<Object[]> enrollRows = enrollmentRepository.countByCourseIds(courseIds);
                    if (enrollRows != null) {
                        for (Object[] row : enrollRows) {
                            if (row != null && row.length >= 2 && row[0] != null && row[1] != null) {
                                enrollCountMap.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }

            for (Course c : courses) {
                if (c.getCategory() != null) c.getCategory().getName();
                if (c.getDepartment() != null) c.getDepartment().getName();

                c.setModuleCount(modCountMap.getOrDefault(c.getId(), 0));
                c.setLessonCount(lesCountMap.getOrDefault(c.getId(), 0));
                c.setEnrollmentCount(enrollCountMap.getOrDefault(c.getId(), 0));
            }
        }
        return page;
    }

    @Override
    @Transactional(readOnly = true)
    public long countTotalCourses() {
        return courseRepository.count();
    }

    @Override
    @Transactional(readOnly = true)
    public long countPublishedCourses() {
        return courseRepository.countByStatus(CourseStatus.PUBLISHED);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> getAvailableLanguages() {
        List<String> langs = courseRepository.findDistinctPublishedLanguages();
        if (langs.isEmpty()) {
            return List.of("Tiếng Việt", "Tiếng Anh");
        }
        return langs;
    }

    private void applyCourseFormData(Course course, CourseForm form) {
        course.setThumbnailUrl(form.getThumbnailUrl());
        course.setShortDescription(form.getShortDescription());
        course.setDescription(form.getDescription());
        course.setAuthorName(form.getAuthorName());
        course.setLanguage(form.getLanguage() != null ? form.getLanguage() : "Tiếng Việt");
        course.setLevel(form.getLevel());
        course.setDurationHours(form.getDurationHours());
        course.setStatus(form.getStatus());
        course.setPrerequisites(form.getPrerequisites());
        course.setTargetAudience(form.getTargetAudience());
        course.setOverviewHighlights(form.getOverviewHighlights());

        if (form.getCategoryId() != null) {
            Category category = categoryRepository.findById(form.getCategoryId()).orElse(null);
            course.setCategory(category);
        } else {
            course.setCategory(null);
        }

        if (form.getDepartmentId() != null) {
            Department department = departmentRepository.findById(form.getDepartmentId()).orElse(null);
            course.setDepartment(department);
        } else {
            course.setDepartment(null);
        }

        if (form.getFacultyId() != null) {
            Faculty faculty = facultyRepository.findById(form.getFacultyId()).orElse(null);
            course.setFaculty(faculty);
        } else {
            course.setFaculty(null);
        }

        // Parse and populate Learning Objectives
        if (form.getLearningObjectivesText() != null) {
            course.getLearningObjectives().clear();
            String[] lines = form.getLearningObjectivesText().split("\\r?\\n");
            int order = 0;
            for (String line : lines) {
                String clean = line.trim();
                if (clean.startsWith("-") || clean.startsWith("•") || clean.startsWith("*") || clean.startsWith("✓")) {
                    clean = clean.substring(1).trim();
                }
                if (!clean.isEmpty()) {
                    course.getLearningObjectives().add(new LearningObjective(course, clean, order++));
                }
            }
        }

        // Parse and populate Skills
        if (form.getSkillsText() != null) {
            course.getSkills().clear();
            String[] tokens = form.getSkillsText().split("[,\\r\\n]+");
            int order = 0;
            for (String t : tokens) {
                String clean = t.trim();
                if (!clean.isEmpty()) {
                    course.getSkills().add(new CourseSkill(course, clean, order++));
                }
            }
        }

        // Parse and populate Tools
        if (form.getToolsText() != null) {
            course.getTools().clear();
            String[] tokens = form.getToolsText().split("[,\\r\\n]+");
            int order = 0;
            for (String t : tokens) {
                String clean = t.trim();
                if (!clean.isEmpty()) {
                    course.getTools().add(new CourseTool(course, clean, order++));
                }
            }
        }

        // Parse FAQs
        if (form.getFaqsText() != null && !form.getFaqsText().trim().isEmpty()) {
            course.getFaqs().clear();
            String[] blocks = form.getFaqsText().split("\\n\\s*\\n");
            int order = 0;
            for (String block : blocks) {
                String[] lines = block.split("\\r?\\n", 2);
                if (lines.length >= 2) {
                    String q = lines[0].replaceFirst("^(Q:|Hỏi:|C:)\\s*", "").trim();
                    String a = lines[1].replaceFirst("^(A:|Đáp:|Trả lời:)\\s*", "").trim();
                    if (!q.isEmpty() && !a.isEmpty()) {
                        course.getFaqs().add(new CourseFAQ(course, q, a, order++));
                    }
                } else if (lines.length == 1 && !lines[0].trim().isEmpty()) {
                    course.getFaqs().add(new CourseFAQ(course, lines[0].trim(), "Đang cập nhật câu trả lời chi tiết.", order++));
                }
            }
        }
    }

    private String generateUniqueSlug(String input, Long excludeCourseId) {
        String baseSlug = toSlug(input);
        if (baseSlug.isEmpty()) {
            baseSlug = "khoa-hoc";
        }
        String candidate = baseSlug;
        int counter = 1;
        while (true) {
            var existing = courseRepository.findBySlug(candidate);
            if (existing.isEmpty() || (excludeCourseId != null && existing.get().getId().equals(excludeCourseId))) {
                return candidate;
            }
            candidate = baseSlug + "-" + counter++;
        }
    }

    private static final Pattern NONLATIN = Pattern.compile("[^\\w-]");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s]");

    public static String toSlug(String input) {
        if (input == null) return "";
        String nowhitespace = WHITESPACE.matcher(input.trim()).replaceAll("-");
        String normalized = Normalizer.normalize(nowhitespace, Normalizer.Form.NFD);
        // Remove diacritical marks (Vietnamese tones)
        String slug = Pattern.compile("\\p{InCombiningDiacriticalMarks}+").matcher(normalized).replaceAll("");
        // Replace special Vietnamese characters
        slug = slug.replace("đ", "d").replace("Đ", "d");
        slug = NONLATIN.matcher(slug).replaceAll("");
        slug = slug.replaceAll("-+", "-");
        slug = slug.replaceAll("^-|-$", "");
        return slug.toLowerCase(Locale.ENGLISH);
    }
}
