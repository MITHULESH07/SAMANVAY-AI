import { useState } from "react"
import CitizenProfileForm from "./CitizenProfile"
import { getCitizenProfile } from "../utils/citizenProfile"

export default function MyProfile(){
  const [profile, setProfile] = useState(() => getCitizenProfile());
  return <CitizenProfileForm mode="edit" initial={profile} onSaved={setProfile} />;
}
