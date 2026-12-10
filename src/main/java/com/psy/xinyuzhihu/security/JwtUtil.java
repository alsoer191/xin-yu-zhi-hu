package com.psy.xinyuzhihu.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与校验（jjwt 0.13）。
 *
 * <p>⚠️ 0.13 的 API 与网上绝大多数教程（0.9.x）完全不同，抄旧写法编译不过：
 * <pre>
 *   旧: Jwts.parser().setSigningKey(key).parseClaimsJws(token).getBody()
 *   新: Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload()
 *
 *   旧: Jwts.builder().setSubject(x).signWith(SignatureAlgorithm.HS256, key)
 *   新: Jwts.builder().subject(x).signWith(key, Jwts.SIG.HS256)
 * </pre>
 *
 * <p>token 里只放 username 与 uid。**不放 college/grade** —— 那正是数据权限的依据，
 * 放进 token 意味着客户端持有的东西参与授权判定；即便签名能防篡改，
 * 也挡住了"改一处就要等 token 过期"的即时性问题。范围一律回库取。
 */
@Component
public class JwtUtil {

    private static final Logger log = LoggerFactory.getLogger(JwtUtil.class);

    private final SecretKey key;
    private final long expireMillis;

    public JwtUtil(@Value("${app.jwt.secret}") String secret,
                   @Value("${app.jwt.expire-minutes:720}") long expireMinutes) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expireMillis = expireMinutes * 60_000L;
    }

    public String generate(Long userId, String username, String role) {
        Date now = new Date();
        return Jwts.builder()
                .subject(username)
                .claim("uid", userId)
                .claim("role", role)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expireMillis))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 解析并校验。
     *
     * <p>返回 null 而不是抛异常：调用方（过滤器）对"token 无效"的处理就是"不设置认证信息"，
     * 让后续的授权规则自然拒绝。抛异常会逼每个调用点写 try/catch，
     * 而漏写一处就变成 500 —— 一个过期的 token 不该产生 500。
     */
    public Claims parse(String token) {
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            // 过期/签名不符/格式错误都会到这里。用 debug 级别：
            // 正常的 token 过期是每天都在发生的事，不该刷 error 日志淹没真正的故障。
            log.debug("token 校验未通过：{}", e.getMessage());
            return null;
        }
    }

    /** 从 Authorization 头里取出裸 token；不是 Bearer 格式返回 null */
    public String resolve(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return null;
        }
        String token = authorizationHeader.substring(7).trim();
        return token.isEmpty() ? null : token;
    }
}
