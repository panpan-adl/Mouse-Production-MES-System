package com.mouse.mes.config;

import com.mouse.mes.util.Passwords;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class PasswordMigration implements ApplicationRunner {
    private final JdbcTemplate db;

    public PasswordMigration(JdbcTemplate db) {
        this.db = db;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var accounts = db.query(
                "SELECT id, password FROM t_user WHERE password IS NOT NULL AND password <> ''",
                (rs, row) -> new LegacyPassword(rs.getLong("id"), rs.getString("password")));
        for (var account : accounts) {
            if (account.value().isBlank() || Passwords.isEncoded(account.value())) {
                continue;
            }
            db.update("UPDATE t_user SET password=? WHERE id=? AND BINARY password=BINARY ?",
                    Passwords.encode(account.value()), account.id(), account.value());
        }
        // 演示环境早期脚本创建了账号但漏填密码。只修复空密码，不覆盖用户已经修改过的密码。
        for (String userCode : List.of("101001", "102001", "103001", "104001", "105001",
                "106001", "107001", "108001", "109001", "110001", "111001")) {
            db.update("UPDATE t_user SET password=? WHERE user_code=? AND (password IS NULL OR TRIM(password)='')",
                    Passwords.encode("123456"), userCode);
        }
    }

    private record LegacyPassword(long id, String value) {}
}
