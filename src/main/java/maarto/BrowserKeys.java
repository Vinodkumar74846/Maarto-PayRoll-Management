package maarto;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import nl.martijndwars.webpush.Utils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class BrowserKeys {
  private final JdbcTemplate db;
  private final String secret;

  BrowserKeys(JdbcTemplate db, @Value("${app.key}") String secret) {
    this.db = db;
    this.secret = secret;
  }

  // Serialize first boot across replicas. Never send the private key to clients.
  @Transactional
  String[] load() throws GeneralSecurityException {
    var row = db.queryForMap("select * from browser_push_key where id=1 for update");
    if (row.get("public_key") != null) {
      var cipher = Encryptors.delux(secret, (String) row.get("salt"));
      return new String[]{(String) row.get("public_key"), cipher.decrypt((String) row.get("protected_key"))};
    }
    var generator = KeyPairGenerator.getInstance("EC", "BC");
    generator.initialize(new ECGenParameterSpec("secp256r1"));
    var pair = generator.generateKeyPair();
    var encoder = Base64.getUrlEncoder().withoutPadding();
    String pub = encoder.encodeToString(Utils.encode((org.bouncycastle.jce.interfaces.ECPublicKey) pair.getPublic()));
    String priv = encoder.encodeToString(Utils.encode((org.bouncycastle.jce.interfaces.ECPrivateKey) pair.getPrivate()));
    String salt = KeyGenerators.string().generateKey();
    db.update("update browser_push_key set public_key=?,salt=?,protected_key=? where id=1",
      pub, salt, Encryptors.delux(secret, salt).encrypt(priv));
    return new String[]{pub, priv};
  }
}
