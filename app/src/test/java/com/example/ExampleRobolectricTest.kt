package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.GitHubAuthStorage
import com.example.model.GitHubUser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("استوديو الكود الذكي", appName)
  }

  @Test
  fun `github auth storage saves and clears session`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val storage = GitHubAuthStorage(context)
    storage.clearGitHubSession()

    val account = GitHubUser(
      id = 42L,
      login = "octodev",
      name = "Octo Dev",
      avatarUrl = "https://example.com/avatar.png",
      email = "octo@example.com",
    )
    storage.saveGitHubSession("gho_test_token_1234567890", account)
    val loaded = storage.githubSessionFlow.first()
    assertTrue(loaded.connected)
    assertEquals("gho_test_token_1234567890", loaded.accessToken)
    assertEquals("octodev", loaded.user?.login)
    assertEquals("octo@example.com", loaded.user?.email)

    storage.clearGitHubSession()
    val cleared = storage.githubSessionFlow.first()
    assertFalse(cleared.connected)
  }
}
