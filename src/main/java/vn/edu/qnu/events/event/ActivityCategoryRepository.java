package vn.edu.qnu.events.event;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ActivityCategoryRepository extends JpaRepository<ActivityCategory, String> {

    List<ActivityCategory> findByActiveTrueOrderByCodeAsc();
}
