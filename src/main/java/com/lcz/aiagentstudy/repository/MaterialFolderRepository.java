package com.lcz.aiagentstudy.repository;

import com.lcz.aiagentstudy.exception.BadRequestException;
import com.lcz.aiagentstudy.exception.ForbiddenException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class MaterialFolderRepository {
    private static final RowMapper<Folder> FOLDER = (rs, rowNum) ->
            new Folder(rs.getObject("id", UUID.class), rs.getString("name"));

    private final JdbcTemplate jdbc;

    public record Folder(UUID id, String name) {
    }

    public List<Folder> list(UUID userId) {
        return jdbc.query("select id, name from t_material_folder where user_id = ? order by name, id",
                FOLDER, userId);
    }

    public Folder create(UUID userId, String name) {
        try {
            return jdbc.queryForObject("""
                    insert into t_material_folder (user_id, name) values (?, ?) returning id, name
                    """, FOLDER, userId, name);
        } catch (DuplicateKeyException e) {
            throw new BadRequestException("已存在同名文件夹");
        }
    }

    public Folder rename(UUID userId, UUID folderId, String name) {
        try {
            return jdbc.query("""
                    update t_material_folder set name = ? where user_id = ? and id = ? returning id, name
                    """, FOLDER, name, userId, folderId).stream().findFirst()
                    .orElseThrow(() -> new ForbiddenException("文件夹不存在或无权访问"));
        } catch (DuplicateKeyException e) {
            throw new BadRequestException("已存在同名文件夹");
        }
    }

    public void requireDestination(UUID userId, UUID folderId) {
        if (folderId == null) return;
        boolean owned = Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from t_material_folder where user_id = ? and id = ?)
                """, Boolean.class, userId, folderId));
        if (!owned) throw new ForbiddenException("文件夹不存在或无权访问");
    }
}
