package ai.samanvay.common.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class CitizenProfile {
    private String id;
    private String name;
    private String dob;
    private String gender;
    private String state;
    private String city;
    private String pincode;
    private String mobile;
    private String email;
    private String address;
    private boolean verified;

    public CitizenProfile() {}

    public CitizenProfile(String id, String name, String dob, String gender, String state, String city,
                          String pincode, String mobile, String email, String address, boolean verified) {
        this.id = id;
        this.name = name;
        this.dob = dob;
        this.gender = gender;
        this.state = state;
        this.city = city;
        this.pincode = pincode;
        this.mobile = mobile;
        this.email = email;
        this.address = address;
        this.verified = verified;
    }

    public static CitizenProfile defaultDemoCitizen() {
        return new CitizenProfile(
                "CIT-2026-8841",
                "Aarav Sharma",
                "1995-06-14",
                "Male",
                "Tamil Nadu",
                "Chennai",
                "600028",
                "+91-98XXXXXX42",
                "aarav.s.demo@samanvay.ai",
                null,
                true
        );
    }

    public static CitizenProfile resolveActiveCitizen(Map<String, Object> override) {
        CitizenProfile def = defaultDemoCitizen();
        if (override == null || override.isEmpty()) {
            return def;
        }
        String id = pick(override.get("citizenId"), def.getId());
        return new CitizenProfile(
                id,
                pick(override.get("name"), def.getName()),
                pick(override.get("dateOfBirth"), def.getDob()),
                pick(override.get("gender"), def.getGender()),
                pick(override.get("state"), def.getState()),
                pick(override.get("city"), def.getCity()),
                pick(override.get("pinCode"), def.getPincode()),
                pick(override.get("mobile"), def.getMobile()),
                pick(override.get("email"), def.getEmail()),
                pick(override.get("address"), ""),
                true
        );
    }

    private static String pick(Object v, String fallback) {
        if (v instanceof String s && !s.isEmpty()) {
            return s.length() > 120 ? s.substring(0, 120) : s;
        }
        return fallback;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDob() { return dob; }
    public void setDob(String dob) { this.dob = dob; }
    public String getGender() { return gender; }
    public void setGender(String gender) { this.gender = gender; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public String getPincode() { return pincode; }
    public void setPincode(String pincode) { this.pincode = pincode; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public boolean isVerified() { return verified; }
    public void setVerified(boolean verified) { this.verified = verified; }
}
