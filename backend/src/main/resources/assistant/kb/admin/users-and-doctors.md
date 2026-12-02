---
id: admin.users
title: Users, roles and doctors
module: administration
audience: [admin]
status: implemented
---

# Users, roles and doctors

{{menu.users}} lists the accounts.

## Create a staff account
Click {{btn.newStaff}}, enter the name, the e-mail address (it cannot be changed later) and the role: doctor, secretary or administrator. The person receives an e-mail to set their password (link valid 24 hours). For a doctor, the doctor profile opens right after creation. Patient accounts are only created by online registration.

## Doctor settings
For a doctor, click {{btn.editDoctorProfile}} to set the specialty (common specialties are suggested, any text is accepted) and the appointment duration: 10 to 120 minutes, a multiple of 5. The duration defines the slot grid.

## Role and access
Change a role with the role list in the row: a confirmation explains what the person gains or loses, and the change is recorded in the audit log. It applies at the person's next action. Disable an account to block it at once; re-enabling does not restore old sessions. You cannot disable your own account or change your own role.
