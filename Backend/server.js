const express = require("express");

const cors = require("cors");

require("dotenv").config();

const pool = require("./db");

const app = express();

const server = require("http").createServer(app);

const io = new (require("socket.io").Server)(server);

const PORT = process.env.PORT || 3000;

const bcrypt = require("bcryptjs");

const jwt = require("jsonwebtoken");

app.use(cors());

app.use(express.json({ limit: "20mb" }));

function authenticateToken(req, res, next) {

    const authHeader = req.headers["authorization"];

    const token = authHeader && authHeader.split(" ")[1];

    if (!token) {

        return res.status(401).json({

            error: "Authentication token required"

        });

    }

    jwt.verify(token, process.env.JWT_SECRET, (err, user) => {

        if (err) {

            return res.status(403).json({

                error: "Invalid or expired token"

            });

        }

        req.userId = user.userId;

        next();

    });

}

// Test endpoint

app.get("/", (req, res) => {

    res.json({

        message: "StudySync API is running!"

    });

});

// Retrieve all study groups

// Retrieve all study groups with GPS coordinates

// Retrieve all study groups and the current user's membership status

app.get("/groups", authenticateToken, async (req, res) => {

    try {

        const userId = req.userId;

        const result = await pool.query(

            `

            SELECT

                sg.id,

                sg.course,

                sg.title,

                sg.location,

                sg.time,

                sg.members,

                ST_Y(sg.coordinates::geometry) AS latitude,

                ST_X(sg.coordinates::geometry) AS longitude,

                EXISTS (

                    SELECT 1

                    FROM group_members gm

                    WHERE gm.group_id = sg.id

                    AND gm.user_id = $1

                ) AS joined

            FROM study_groups sg

            ORDER BY sg.created_at DESC, sg.id DESC

            `,

            [userId]

        );

        res.json(result.rows);

    } catch (error) {

        console.error("Get groups error:", error);

        res.status(500).json({

            error: "Failed to retrieve study groups"

        });

    }

});

// Create a new study group

// Create a study group and automatically register its creator

app.post("/groups", authenticateToken, async (req, res) => {

    const client = await pool.connect();

    try {

        const {

            course,

            title,

            location,

            time,

            latitude,

            longitude

        } = req.body;

        const userId = req.userId;

        if (![course, title, location, time].every(

            value =>

                typeof value === "string" &&

                value.trim().length > 0

        )) {

            return res.status(400).json({

                error: "All fields are required"

            });

        }

        const lat = Number(latitude);

        const lng = Number(longitude);

        if (

            latitude == null ||

            longitude == null ||

            !Number.isFinite(lat) ||

            !Number.isFinite(lng) ||

            lat < -90 || lat > 90 ||

            lng < -180 || lng > 180

        ) {

            return res.status(400).json({

                error: "Valid coordinates are required"

            });

        }

        await client.query("BEGIN");

        // 1. Create the study group

        const groupResult = await client.query(

            `

            INSERT INTO study_groups

            (course, title, location, time, members, coordinates)

            VALUES (

                $1, $2, $3, $4, 1,

                ST_SetSRID(

                    ST_MakePoint($6, $5), 4326

                )::geography

            )

            RETURNING

                id, course, title, location, time, members,

                ST_Y(coordinates::geometry) AS latitude,

                ST_X(coordinates::geometry) AS longitude

            `,

            [

                course.trim(),

                title.trim(),

                location.trim(),

                time.trim(),

                lat,

                lng

            ]

        );

        const newGroup = groupResult.rows[0];

        // 2. Automatically register the creator

        await client.query(

            `

            INSERT INTO group_members

            (group_id, user_id)

            VALUES ($1, $2)

            `,

            [newGroup.id, userId]

        );

        // 3. Commit both operations

        await client.query("COMMIT");

        // 4. Return the created group

        res.status(201).json({

            ...newGroup,

            joined: true

        });

    } catch (error) {

        await client.query("ROLLBACK");

        console.error("Create group error:", error);

        res.status(500).json({

            error: "Failed to create study group"

        });

    } finally {

        client.release();

    }

});

// Register a new user

app.post("/auth/signup", async (req, res) => {

    try {

        const { firstName, lastName, email, password } = req.body;

        // Validate required fields

        if (![firstName, lastName, email, password].every(

            value => typeof value === "string" && value.trim().length > 0

        )) {

            return res.status(400).json({

                error: "All fields are required"

            });

        }

        const normalizedEmail = email.trim().toLowerCase();

        if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {

            return res.status(400).json({

                error: "Invalid email address"

            });

        }

        if (password.length < 8) {

            return res.status(400).json({

                error: "Password must be at least 8 characters"

            });

        }

        // Check whether email already exists

        const existingUser = await pool.query(

            "SELECT id FROM users WHERE email = $1",

            [normalizedEmail]

        );

        if (existingUser.rows.length > 0) {

            return res.status(409).json({

                error: "An account with this email already exists"

            });

        }

        // Hash password

        const passwordHash = await bcrypt.hash(password, 12);

        // Insert user into PostgreSQL

        const result = await pool.query(

            `INSERT INTO users

             (first_name, last_name, email, password_hash)

             VALUES ($1, $2, $3, $4)

             RETURNING id, first_name, last_name, email, created_at`,

            [

                firstName.trim(),

                lastName.trim(),

                normalizedEmail,

                passwordHash

            ]

        );

        res.status(201).json({

            message: "Account created successfully",

            user: result.rows[0]

        });

    } catch (error) {

        console.error("Signup error:", error);

        res.status(500).json({

            error: "Failed to create account"

        });

    }

});

// Authenticate an existing user

app.post("/auth/login", async (req, res) => {

    try {

        const { email, password } = req.body;

        if (

            typeof email !== "string" ||

            typeof password !== "string" ||

            !email.trim() ||

            !password

        ) {

            return res.status(400).json({

                error: "Email and password are required"

            });

        }

        // Find user

        const result = await pool.query(

            "SELECT * FROM users WHERE email = $1",

            [email.trim().toLowerCase()]

        );

        if (result.rows.length === 0) {

            return res.status(401).json({

                error: "Invalid email or password"

            });

        }

        const user = result.rows[0];

        // Verify password

        const passwordMatches = await bcrypt.compare(

            password,

            user.password_hash

        );

        if (!passwordMatches) {

            return res.status(401).json({

                error: "Invalid email or password"

            });

        }

        // Generate authentication token

        const token = jwt.sign(

            {

                userId: user.id,

                email: user.email

            },

            process.env.JWT_SECRET,

            {

                expiresIn: "7d"

            }

        );

        res.json({

            message: "Login successful",

            token,

            user: {

                id: user.id,

                first_name: user.first_name,

                last_name: user.last_name,

                email: user.email

            }

        });

    } catch (error) {

        console.error("Login error:", error);

        res.status(500).json({

            error: "Login failed"

        });

    }

});

app.post("/groups/:id/join", authenticateToken, async (req, res) => {

    const groupId = Number(req.params.id);

    const userId = req.userId;

    if (!Number.isInteger(groupId) || groupId <= 0) {

        return res.status(400).json({

            error: "Invalid study group ID"

        });

    }

    const client = await pool.connect();

    try {

        await client.query("BEGIN");

        // Check whether the study group exists

      const group = await client.query(

    `SELECT id

     FROM study_groups

     WHERE id = $1

     FOR UPDATE`,

    [groupId]

);

        if (group.rows.length === 0) {

            await client.query("ROLLBACK");

            return res.status(404).json({

                error: "Study group not found"

            });

        }

        // Register the student as a member

        const membership = await client.query(

            `INSERT INTO group_members (group_id, user_id)

             VALUES ($1, $2)

             ON CONFLICT (group_id, user_id) DO NOTHING

             RETURNING group_id, user_id, joined_at`,

            [groupId, userId]

        );

        const joined = membership.rowCount > 0;

        // Update the actual membership count

        const countResult = await client.query(

            `UPDATE study_groups

             SET members = (

                 SELECT COUNT(*)

                 FROM group_members

                 WHERE group_id = $1

             )

             WHERE id = $1

             RETURNING members`,

            [groupId]

        );

        await client.query("COMMIT");
        io.to(chatRoom(groupId)).emit("members_changed");

        res.json({

            message: joined

                ? "Successfully joined study group"

                : "You have already joined this group",

           joined: true,

        members: countResult.rows[0].members

        });

    } catch (error) {

        await client.query("ROLLBACK");

        console.error("Join group error:", error);

        res.status(500).json({

            error: "Failed to join study group"

        });

    } finally {

        client.release();

    }

});

// ============================================

// LEAVE A STUDY GROUP

// ============================================

app.post("/groups/:id/leave", authenticateToken, async (req, res) => {

    const groupId = Number(req.params.id);

    const userId = req.userId;

    // Validate the study group ID

    if (!Number.isInteger(groupId) || groupId <= 0) {

        return res.status(400).json({

            error: "Invalid study group ID"

        });

    }

    let client;

    try {

        client = await pool.connect();

        await client.query("BEGIN");

        // 1. Check that the study group exists

        // Lock the group during membership changes

        const group = await client.query(

            `SELECT id

             FROM study_groups

             WHERE id = $1

             FOR UPDATE`,

            [groupId]

        );

        if (group.rows.length === 0) {

            await client.query("ROLLBACK");

            return res.status(404).json({

                error: "Study group not found"

            });

        }

        // 2. Remove the authenticated student's membership

        const membership = await client.query(

            `DELETE FROM group_members

             WHERE group_id = $1

             AND user_id = $2

             RETURNING group_id, user_id`,

            [groupId, userId]

        );

        const left = membership.rowCount > 0;

        // 3. Recalculate the actual membership count

        const countResult = await client.query(

            `UPDATE study_groups

             SET members = (

                 SELECT COUNT(*)

                 FROM group_members

                 WHERE group_id = $1

             )

             WHERE id = $1

             RETURNING members`,

            [groupId]

        );

        // 4. Commit the transaction

        await client.query("COMMIT");

        for (const socket of await io.in(chatRoom(groupId)).fetchSockets()) {

            if (socket.user?.userId === userId) {
                await socket.leave(chatRoom(groupId));
                socket.emit("membership_revoked", groupId);
            }

        }
        io.to(chatRoom(groupId)).emit("members_changed");

        // 5. Return updated membership information

        res.json({

            message: left

                ? "Successfully left study group"

                : "You are not a member of this group",

            joined: false,

            members: countResult.rows[0].members

        });

    } catch (error) {

        if (client) {

            await client.query("ROLLBACK");

        }

        console.error("Leave group error:", error);

        res.status(500).json({

            error: "Failed to leave study group"

        });

    } finally {

        if (client) {

            client.release();

        }

    }

});

// Retrieve nearby study groups using the student's GPS location

app.get("/groups/nearby", authenticateToken, async (req, res) => {

    try {

       const { latitude, longitude, radius = "all" } = req.query;

        const lat = Number(latitude);

        const lng = Number(longitude);

        const allDistances = radius === "all";

        const radiusKm = allDistances ? null : Number(radius);

        // Validate coordinates

        if (

            latitude == null ||

            longitude == null ||

            !Number.isFinite(lat) ||

            !Number.isFinite(lng) ||

            lat < -90 || lat > 90 ||

            lng < -180 || lng > 180

        ) {

            return res.status(400).json({

                error: "Valid coordinates are required"

            });

        }

        // Only allow the supported search distances

       if (!allDistances && ![1, 3, 5].includes(radiusKm)) {

    return res.status(400).json({

        error: "Radius must be 1, 3, 5, or all"

    });

}

        const userId = req.userId;

        const result = await pool.query(

            `

            SELECT

                sg.id,

                sg.course,

                sg.title,

                sg.location,

                sg.time,

                sg.members,

                ST_Y(sg.coordinates::geometry) AS latitude,

                ST_X(sg.coordinates::geometry) AS longitude,

                ROUND(

                    (

                        ST_Distance(

                            sg.coordinates,

                            ST_SetSRID(

                                ST_MakePoint($2, $1),

                                4326

                            )::geography

                        ) / 1000

                    )::numeric,

                    2

                ) AS distance_km,

                EXISTS (

                    SELECT 1

                    FROM group_members gm

                    WHERE gm.group_id = sg.id

                    AND gm.user_id = $4

                ) AS joined

            FROM study_groups sg

            WHERE sg.coordinates IS NOT NULL

AND (

    $3::numeric IS NULL

    OR ST_DWithin(

        sg.coordinates,

        ST_SetSRID(

            ST_MakePoint($2, $1),

            4326

        )::geography,

        $3::numeric * 1000

    )

)

ORDER BY distance_km ASC, sg.id ASC

            `,

            [lat, lng, radiusKm, userId]

        );

       res.json({

    radius_km: radiusKm,

    all_distances: allDistances,

    total_groups: result.rows.length,

    groups: result.rows

});

    } catch (error) {

        console.error("Nearby groups error:", error);

        res.status(500).json({

            error: "Failed to retrieve nearby study groups"

        });

    }

});

// Chat: all reads and writes require current membership.

const chatRoom = id => `group:${id}`;

app.get('/groups/:id/members', authenticateToken, async (req, res) => {
    const groupId = Number(req.params.id);
    if (!Number.isInteger(groupId) || groupId <= 0 || groupId > 2147483647) {
        return res.status(400).json({ error: 'Invalid study group ID' });
    }
    try {
        const result = await pool.query(`
            SELECT u.id, u.first_name, u.last_name, gm.joined_at,
                   (u.id = $2) AS is_me
            FROM group_members gm JOIN users u ON u.id = gm.user_id
            WHERE gm.group_id = $1 AND EXISTS (
                SELECT 1 FROM group_members
                WHERE group_id = $1 AND user_id = $2
            )
            ORDER BY (u.id = $2) DESC, gm.joined_at, u.id
        `, [groupId, req.userId]);
        if (!result.rowCount) return res.status(403).json({ error: 'Join the group first' });
        res.json({ total_members: result.rowCount, members: result.rows });
    } catch (error) {
        console.error('Get group members error:', error);
        res.status(500).json({ error: 'Failed to retrieve group members' });
    }
});


async function member(userId, groupId) {

    return (await pool.query('SELECT 1 FROM group_members WHERE user_id=$1 AND group_id=$2', [userId, groupId])).rowCount > 0;

}

const messageSelect = `SELECT m.id,m.group_id,m.user_id,m.kind,m.body,m.created_at,u.first_name || ' ' || u.last_name AS sender FROM chat_messages m JOIN users u ON u.id=m.user_id`;

app.get('/groups/:id/messages', authenticateToken, async (req,res) => {

    try {

        if (!await member(req.userId, req.params.id)) return res.status(403).json({error:'Join the group first'});

        const r = await pool.query(messageSelect+' WHERE m.group_id=$1 ORDER BY m.id DESC LIMIT 100',[req.params.id]);

        res.json(r.rows.reverse());

    } catch(e) { res.status(500).json({error:'Could not load messages'}); }

});

app.post('/groups/:id/messages', authenticateToken, express.json({limit:'20mb'}), async (req,res) => {

    const {kind='TEXT',body}=req.body;

    if (!['TEXT','AUDIO','VIDEO'].includes(kind) || typeof body !== 'string' || !body.trim() || body.length > (kind==='TEXT'?4000:18000000)) return res.status(400).json({error:'Invalid message'});

    if (kind !== 'TEXT' && !/^[A-Za-z0-9+/]+={0,2}$/.test(body)) return res.status(400).json({error:'Invalid media'});

    let c;

    try {

        c=await pool.connect(); await c.query('BEGIN');

        await c.query('SELECT id FROM study_groups WHERE id=$1 FOR UPDATE',[req.params.id]);

        if (!(await c.query('SELECT 1 FROM group_members WHERE user_id=$1 AND group_id=$2',[req.userId,req.params.id])).rowCount) { await c.query('ROLLBACK'); return res.status(403).json({error:'Join the group first'}); }

        const r=await c.query('INSERT INTO chat_messages(group_id,user_id,kind,body) VALUES($1,$2,$3,$4) RETURNING id',[req.params.id,req.userId,kind,body]);

        const msg=(await c.query(messageSelect+' WHERE m.id=$1',[r.rows[0].id])).rows[0];

        await c.query('COMMIT');

        // Notify clients to fetch authorized history, never broadcast private media.

        io.to(chatRoom(req.params.id)).emit('messages_changed');

        res.status(201).json(msg);

    } catch(e) { if(c) await c.query('ROLLBACK').catch(()=>{}); res.status(500).json({error:'Could not send message'}); } finally { if(c)c.release(); }

});

io.use((socket,next)=>{try { socket.user=jwt.verify(socket.handshake.auth.token,process.env.JWT_SECRET); next(); } catch(e){next(new Error('Unauthorized'));}});

io.on('connection',socket=>{

    socket.on('join_group',async id=>{try {if(await member(socket.user.userId,id)){await socket.join(chatRoom(id));socket.emit('messages_changed');socket.emit('members_changed');}}catch(e){socket.emit('chat_error','Unable to join chat');}});

});

server.listen(PORT, "0.0.0.0", () => {

    console.log(`StudySync backend running on port ${PORT}`);

});
