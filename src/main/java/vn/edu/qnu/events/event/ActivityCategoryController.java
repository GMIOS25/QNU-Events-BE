package vn.edu.qnu.events.event;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/activity-categories")
public class ActivityCategoryController {

    private final ActivityCategoryRepository activityCategoryRepository;

    public ActivityCategoryController(ActivityCategoryRepository activityCategoryRepository) {
        this.activityCategoryRepository = activityCategoryRepository;
    }

    @GetMapping
    public List<ActivityCategoryItem> listActiveCategories() {
        return activityCategoryRepository.findByActiveTrueOrderByCodeAsc().stream()
                .map(ActivityCategoryItem::from)
                .toList();
    }
}
