package vn.edu.qnu.events.event;

public record ActivityCategoryItem(
        String code,
        String name,
        int defaultPoints
) {

    static ActivityCategoryItem from(ActivityCategory category) {
        return new ActivityCategoryItem(category.getCode(), category.getName(), category.getDefaultPoints());
    }
}
