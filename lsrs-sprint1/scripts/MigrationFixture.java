import org.flywaydb.core.Flyway;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Test-only helper. The Python verification runner supplies a fresh temporary DB. */
class MigrationFixture {
    public static void main(String[] args) throws Exception {
        String url=args[0], migrations=args[1], secret=args[2];
        Flyway.configure().dataSource(url,"sa","").locations("filesystem:"+migrations).target("2").load().migrate();
        try(Connection db=DriverManager.getConnection(url,"sa","")) {
            var now=Instant.now();var z=now.atZone(ZoneId.of("Asia/Seoul"));
            var start=z.withMinute((z.getMinute()/30)*30).withSecond(0).withNano(0).plusMinutes(30);
            if(start.getHour()==23 && start.getMinute()==30)start=start.plusMinutes(30);
            try(var s=db.createStatement()) {
                s.executeUpdate("INSERT INTO policy_version(version_no,mode,normal_max_minutes,exam_max_minutes,grace_minutes,reservation_unit_minutes,no_show_threshold,restriction_days,created_at) VALUES(1,'NORMAL',240,180,15,30,3,3,CURRENT_TIMESTAMP)");
            }
            String hash=new BCryptPasswordEncoder(11).encode("Migration123!");
            try(var s=db.prepareStatement("INSERT INTO app_user(student_no,email,password_hash,role,status,no_show_count,created_at) VALUES(?,?,?,?, 'ACTIVE',?,CURRENT_TIMESTAMP)")){
                s.setString(1,"20268888");s.setString(2,"existing@example.test");s.setString(3,hash);s.setString(4,"STUDENT");s.setInt(5,2);s.executeUpdate();
                s.setString(1,null);s.setString(2,"admin@example.test");s.setString(4,"ADMIN");s.setInt(5,0);s.executeUpdate();
            }
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            String token=Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("LSRS-SEAT-QR-v1:C03".getBytes(StandardCharsets.UTF_8)));
            String qrHash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
            try(var s=db.prepareStatement("INSERT INTO seat(code,zone,qr_token_hash) VALUES('C03','QUIET',?)")){s.setString(1,qrHash);s.executeUpdate();}
            try(var s=db.prepareStatement("INSERT INTO reservation(user_id,seat_id,policy_version_id,start_at,end_at,reserved_at,check_in_deadline_at,status) VALUES(1,1,1,?,?,CURRENT_TIMESTAMP,?,'RESERVED')")){
                s.setObject(1,start.toOffsetDateTime());s.setObject(2,start.plusHours(1).toOffsetDateTime());s.setObject(3,start.plusMinutes(15).toOffsetDateTime());s.executeUpdate();
            }
        }
        System.out.println("V1_V2_FIXTURE_READY");
    }
}
