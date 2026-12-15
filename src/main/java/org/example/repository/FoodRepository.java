package org.example.repository;

import org.example.entity.Food;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface FoodRepository extends JpaRepository<Food, Long> {
    /**
     * Tìm món đang bán bằng index FULLTEXT ngram {@code idx_foods_search}. MATCH chỉ dùng để lấy
     * ứng viên qua index; điều kiện LIKE giữ nguyên ngữ nghĩa của truy vấn cũ (khớp chuỗi con,
     * không phân biệt hoa thường, có phân biệt dấu), nên kết quả không rộng hơn {@link #searchActiveLike}.
     */
    String FULLTEXT_SEARCH = """
            select f.* from foods f
            where match(f.name, f.description) against (:phrase in boolean mode)
              and f.status = 'ACTIVE' and (:categoryId is null or f.category_id = :categoryId)
              and (lower(f.name) like lower(concat('%', :pattern, '%')) escape '!'
                   or lower(f.description) like lower(concat('%', :pattern, '%')) escape '!')
            order by f.id""";

    @Modifying(clearAutomatically = true)
    @Query("update Food f set f.stockQuantity = f.stockQuantity - :quantity "
            + "where f.id = :id and f.stockQuantity >= :quantity")
    int reserveStock(@Param("id") Long id, @Param("quantity") Integer quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Food f set f.stockQuantity = f.stockQuantity + :quantity where f.id = :id")
    int releaseStock(@Param("id") Long id, @Param("quantity") Integer quantity);

    @Query("""
            select f from Food f
            where f.status = 'ACTIVE' and (:categoryId is null or f.categoryId = :categoryId)
            order by f.id""")
    List<Food> findActive(Long categoryId);

    /**
     * Tìm món đang bán theo từ khóa đã trim. Dùng FULLTEXT khi mọi từ trong từ khóa có ít nhất
     * 2 ký tự chữ hoặc số (ngram 2 ký tự khớp được); các trường hợp khác (1 ký tự, ký tự đặc biệt)
     * quay về LIKE quét bảng như trước.
     */
    default List<Food> searchActive(String keyword, Long categoryId) {
        String pattern = escapeLike(keyword);
        if (canUseFulltext(keyword)) {
            return searchActiveFulltext('"' + keyword + '"', pattern, categoryId);
        }
        return searchActiveLike(pattern, categoryId);
    }

    @Query(value = FULLTEXT_SEARCH, nativeQuery = true)
    List<Food> searchActiveFulltext(String phrase, String pattern, Long categoryId);

    /** Khớp chuỗi con bằng LIKE, quét bảng; {@code pattern} đã escape bằng {@link #escapeLike}. */
    @Query("""
            select f from Food f
            where f.status = 'ACTIVE' and (:categoryId is null or f.categoryId = :categoryId)
              and (lower(f.name) like lower(concat('%', :pattern, '%')) escape '!'
                   or lower(f.description) like lower(concat('%', :pattern, '%')) escape '!')
            order by f.id""")
    List<Food> searchActiveLike(String pattern, Long categoryId);

    boolean existsByName(String name);
    boolean existsByNameAndIdNot(String name, Long id);

    /**
     * FULLTEXT chỉ an toàn khi từ khóa không chứa toán tử boolean mode ({@code + - * " ( ) ~ < > @})
     * và mọi từ đủ dài cho ngram 2 ký tự.
     */
    static boolean canUseFulltext(String keyword) {
        String[] words = keyword.trim().split(" +");
        for (String word : words) {
            if (word.codePointCount(0, word.length()) < 2
                    || !word.codePoints().allMatch(Character::isLetterOrDigit)) {
                return false;
            }
        }
        return words.length > 0;
    }

    static String escapeLike(String keyword) {
        return keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
