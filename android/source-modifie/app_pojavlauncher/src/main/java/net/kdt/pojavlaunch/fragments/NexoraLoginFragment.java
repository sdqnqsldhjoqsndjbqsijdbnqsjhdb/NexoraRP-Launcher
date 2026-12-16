package net.kdt.pojavlaunch.fragments;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.nexora.NexoraAccount;

import java.nio.charset.StandardCharsets;

public class NexoraLoginFragment extends Fragment {
    public static final String TAG = "NEXORA_LOGIN_FRAGMENT";
    private static final int ERROR_COLOR = 0xFFFF6B6B;
    private static final int INFO_COLOR = 0xFFB2B2B2;

    private EditText mIdentifier;
    private EditText mPassword;
    private EditText mRegisterUsername;
    private EditText mRegisterEmail;
    private EditText mRegisterPassword;
    private Button mLoginButton;
    private Button mRegisterButton;
    private Button mLogoutButton;
    private TextView mStatus;
    private TextView mMessage;
    private Handler mMainHandler;
    private boolean mBusy;

    public NexoraLoginFragment() {
        super(R.layout.fragment_nexora_login);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mMainHandler = new Handler(Looper.getMainLooper());
        mIdentifier = view.findViewById(R.id.nexora_identifier);
        mPassword = view.findViewById(R.id.nexora_password);
        mRegisterUsername = view.findViewById(R.id.nexora_register_username);
        mRegisterEmail = view.findViewById(R.id.nexora_register_email);
        mRegisterPassword = view.findViewById(R.id.nexora_register_password);
        mLoginButton = view.findViewById(R.id.nexora_login_button);
        mRegisterButton = view.findViewById(R.id.nexora_register_button);
        mLogoutButton = view.findViewById(R.id.nexora_logout_button);
        mStatus = view.findViewById(R.id.nexora_status);
        mMessage = view.findViewById(R.id.nexora_message);

        mLoginButton.setOnClickListener(v -> performLogin());
        mRegisterButton.setOnClickListener(v -> performRegister());
        mLogoutButton.setOnClickListener(v -> performLogout());
        updateStatus();
    }

    private void updateStatus() {
        NexoraAccount.Session session = NexoraAccount.getValidSession(requireContext());
        if (session == null) {
            mStatus.setText(R.string.nexora_status_disconnected);
            mLogoutButton.setVisibility(View.GONE);
        } else {
            String label = session.username;
            if (session.email != null && !session.email.isEmpty()) {
                label += " (" + session.email + ")";
            }
            mStatus.setText(getString(R.string.nexora_status_connected, label));
            mLogoutButton.setVisibility(View.VISIBLE);
        }
    }

    private void setBusy(boolean busy, int progressRes) {
        mBusy = busy;
        mLoginButton.setEnabled(!busy);
        mRegisterButton.setEnabled(!busy);
        mLogoutButton.setEnabled(!busy);
        if (busy) {
            showMessage(getString(progressRes), false);
        } else {
            showMessage("", true);
        }
    }

    private void showMessage(String text, boolean error) {
        mMessage.setTextColor(error ? ERROR_COLOR : INFO_COLOR);
        mMessage.setText(text);
    }

    private void performLogin() {
        if (mBusy) return;
        final String identifier = mIdentifier.getText().toString().trim();
        final String password = mPassword.getText().toString();
        if (identifier.isEmpty()) {
            showMessage(getString(R.string.nexora_error_identifier_required), true);
            return;
        }
        if (password.isEmpty()) {
            showMessage(getString(R.string.nexora_error_password_required), true);
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        setBusy(true, R.string.nexora_login_in_progress);
        new Thread(() -> {
            try {
                final NexoraAccount.Session session = NexoraAccount.login(appContext, identifier, password);
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    mPassword.setText("");
                    Toast.makeText(requireContext(), getString(R.string.nexora_login_success, session.username), Toast.LENGTH_LONG).show();
                    Tools.backToMainMenu(requireActivity());
                });
            } catch (final NexoraAccount.ApiException e) {
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    showMessage(e.getMessage() == null ? getString(R.string.nexora_error_generic) : e.getMessage(), true);
                });
            } catch (final Exception e) {
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    showMessage(getString(R.string.nexora_error_generic), true);
                });
            }
        }, "NexoraLogin").start();
    }

    private void performRegister() {
        if (mBusy) return;
        final String username = mRegisterUsername.getText().toString().trim();
        final String email = mRegisterEmail.getText().toString().trim();
        final String password = mRegisterPassword.getText().toString();
        if (!username.matches("^[A-Za-z0-9_]{3,16}$")) {
            showMessage(getString(R.string.nexora_error_username_invalid), true);
            return;
        }
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")) {
            showMessage(getString(R.string.nexora_error_email_invalid), true);
            return;
        }
        int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (password.length() < 8 || passwordBytes > 72) {
            showMessage(getString(R.string.nexora_error_password_invalid), true);
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        setBusy(true, R.string.nexora_register_in_progress);
        new Thread(() -> {
            try {
                final NexoraAccount.Session session = NexoraAccount.register(appContext, username, email, password);
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    mRegisterPassword.setText("");
                    Toast.makeText(requireContext(), getString(R.string.nexora_register_success, session.username), Toast.LENGTH_LONG).show();
                    Tools.backToMainMenu(requireActivity());
                });
            } catch (final NexoraAccount.ApiException e) {
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    showMessage(e.getMessage() == null ? getString(R.string.nexora_error_generic) : e.getMessage(), true);
                });
            } catch (final Exception e) {
                mMainHandler.post(() -> {
                    if (!isAdded()) return;
                    setBusy(false, 0);
                    showMessage(getString(R.string.nexora_error_generic), true);
                });
            }
        }, "NexoraRegister").start();
    }

    private void performLogout() {
        NexoraAccount.logout(requireContext());
        mPassword.setText("");
        mRegisterPassword.setText("");
        showMessage("", true);
        Toast.makeText(requireContext(), R.string.nexora_logout_success, Toast.LENGTH_SHORT).show();
        updateStatus();
    }
}
