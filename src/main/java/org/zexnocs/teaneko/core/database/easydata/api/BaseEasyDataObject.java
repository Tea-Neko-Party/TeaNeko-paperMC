package org.zexnocs.teaneko.core.database.easydata.api;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * EasyData 表共享的持久化字段。子类通过 {@link Entity} 和 {@link Table} 声明各自的实体和表，
 * 业务读写通过 {@link IEasyDataDto} 完成。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
@MappedSuperclass
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public abstract class BaseEasyDataObject {
    /**
     * 构造函数。
     * ID 由数据库自动生成。
     * @param namespace 命名空间。
     * @param target 对象。
     * @param key 键。
     * @param value 值。
     */
    public BaseEasyDataObject(String namespace, String target, String key, String value) {
        this.namespace = namespace;
        this.target = target;
        this.key = key;
        this.value = value;
    }

    /**
     * 数据库主键。
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", updatable = false, nullable = false)
    private long id;

    /**
     * 数据的命名空间。
     */
    @Column(name = "namespace", nullable = false)
    private String namespace;

    /**
     * 要储存数据的对象/目标。
     */
    @Column(name = "target", nullable = false)
    private String target;

    /**
     * 数据的键。
     */
    @Column(name = "o_key", nullable = false)
    private String key;

    /**
     * 数据的值。
     */
    @Column(name = "o_value", nullable = false, columnDefinition = "LONGTEXT")
    private String value;

    /**
     * 乐观锁
     */
    @Version
    @Column(name = "version", nullable = false)
    private long version;
}
